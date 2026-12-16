package expert

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/sagernet/sing-box/adapter"
)

func historyWithLiveAndClosed() (*Session, *Flow, *Flow) {
	h := newFlowHistory(4)
	done := h.add(7, adapter.InboundContext{}, nil)
	h.observe(done, 5, true, []byte("hello"), true)
	h.close(done)
	live := h.add(8, adapter.InboundContext{}, nil)
	h.observe(live, 6, false, []byte("sample"), true)
	// A later closed row was not part of the decision.
	h.addRecord(8, adapter.InboundContext{}, nil, "blocked", "policy_reject", true)
	return &Session{running: true, flows: h, ack: Ack{InstanceID: "one", InterfaceID: "nic", Revision: 8}}, done, live
}

func TestClearHistoryIsFencedAtomicAndDoesNotTouchTraffic(t *testing.T) {
	s, done, live := historyWithLiveAndClosed()
	for _, request := range []struct {
		instance, nic string
		revision      int64
		rows          string
	}{
		{"one", "nic", 7, "[1]"}, {"two", "nic", 8, "[1]"}, {"one", "other", 8, "[1]"},
		{"one", "nic", 8, "[1,2]"}, {"one", "nic", 8, "[1,1]"}, {"one", "nic", 8, "[1,900]"},
		{"one", "nic", 8, "[0]"}, {"one", "nic", 8, "[1.2]"}, {"one", "nic", 8, "null"},
		{"one", "nic", 8, "[]"}, {"one", "nic", 8, "[1] trailing"},
	} {
		if err := s.ClearHistoryAt(request.instance, request.nic, request.revision, request.rows); err == nil {
			t.Fatalf("Should refuse %+v", request)
		}
		if len(s.flows.snapshot()) != 3 || done.Inspection == nil {
			t.Fatal("Partial removal on invalid request")
		}
	}
	previous := s.flows.snapshot()
	held := done.Inspection.UploadPrefix
	for range 2 {
		if err := s.ClearHistoryAt("one", "nic", 8, "[1]"); err != nil {
			t.Fatal(err)
		}
	}
	if done.Inspection != nil || strings.Trim(string(held), "\x00") != "" {
		t.Fatal("Inspection retained in the ring")
	}
	if string(previous[0].Inspection.UploadPrefix) != "hello" {
		t.Fatal("An independent reader snapshot was mutated")
	}
	s.flows.observe(live, 4, false, []byte("more"), true)
	rows, dropped := s.flows.snapshotStatus()
	if len(rows) != 2 || rows[0].ID != 2 || rows[0].Closed || rows[0].DownloadBytes != 10 ||
		rows[1].ID != 3 || dropped != 0 || s.flows.nextID != 3 {
		t.Fatal("Removal changed the live flow, lost unselected records or reported an eviction")
	}
}

func TestClearHistoryControlRequiresExactOwnerAndIds(t *testing.T) {
	s, _, _ := historyWithLiveAndClosed()
	control := NewControlServer(context.Background(), "local-fixture")
	control.session = s
	for _, test := range []struct {
		revision int
		ids      string
		code     int
	}{
		{7, "[1]", http.StatusConflict},
		{8, "[1,2]", http.StatusConflict},
		{8, "[1]", http.StatusOK},
	} {
		body := fmt.Sprintf("{\"instance_id\":\"one\",\"interface_id\":\"nic\",\"expected_revision\":%d,\"flow_ids\":%s}", test.revision, test.ids)
		request := httptest.NewRequest(http.MethodPost, "/lernet/v1/clear_history", strings.NewReader(body))
		request.RemoteAddr = "127.0.0.1:10001"
		request.Header.Set("Authorization", "Bearer local-fixture")
		response := httptest.NewRecorder()
		control.ServeHTTP(response, request)
		if response.Code != test.code {
			t.Fatalf("Got %d, wanted %d: %s", response.Code, test.code, response.Body.String())
		}
	}
	if rows := s.flows.snapshot(); len(rows) != 2 || rows[0].ID != 2 {
		t.Fatal("Unexpected history after control acknowledgement")
	}
}
