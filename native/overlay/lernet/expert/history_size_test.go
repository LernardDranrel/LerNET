package expert

import (
	"encoding/json"
	"fmt"
	"strings"
	"testing"

	"github.com/sagernet/sing-box/adapter"
)

func TestHistoryNeverCrowdsAcknowledgementOutOfThePlatformReader(t *testing.T) {
	h := newFlowHistory(500)
	s := &Session{running: true, flows: h, mux: &switchRouter{}, ack: Ack{InstanceID: "one", InterfaceID: "nic", Revision: 8}}
	// Compound rules may list many domains. A formatted matcher is not per-flow
	// evidence, and repeating one for every stream used to make even Stop unverifiable.
	group := strings.Repeat("internal-list.invalid,", 400)
	nodes := make([]string, 48)
	for i := range nodes {
		nodes[i] = fmt.Sprintf("52ccc153-5c0b-d2fc-b926-%012d", i)
	}
	for i := range 500 {
		f := h.add(7, adapter.InboundContext{Network: "tcp", Domain: "page.invalid", RouteRule: group, LerNETNodeIDs: nodes}, nil)
		for j := range 8 {
			h.observe(f, 512, j%2 == 0, make([]byte, 512), true)
		}
		if i >= 2 {
			h.close(f)
		}
	}
	raw := s.Status()
	if len(raw) > 2_000_000 {
		t.Fatalf("Status cannot be read, got %d bytes for 500 real-sized rows", len(raw))
	}
	if strings.Contains(raw, "internal-list") {
		t.Fatal("Unrelated matcher values must not leave the core")
	}
	var observed struct {
		Ack
		Running bool
		Flows   []Flow
	}
	if err := json.Unmarshal([]byte(raw), &observed); err != nil {
		t.Fatal(err)
	}
	if !observed.Running || observed.Ack != s.ack || len(observed.Flows) != 500 {
		t.Fatal("Lost acknowledgements or silently dropped flow IDs")
	}
	for i, row := range observed.Flows {
		if row.ID != int64(i+1) || row.UploadBytes != 2048 || row.DownloadBytes != 2048 ||
			row.Revision != 7 || row.Closed != (i >= 2) || len(row.NodeIDs) != len(nodes) ||
			row.Destination != "page.invalid" {
			t.Fatalf("Lost facts for row %d", i)
		}
		if (i < 2 || i == 499) && (row.Inspection == nil || !row.Inspection.PayloadAvailable) {
			t.Fatalf("Missing priority preview %d", i)
		}
	}
	if !observed.Flows[2].Limited || observed.Flows[499].Limited {
		t.Fatal("Compacted observations must be explicitly distinguishable from complete ones")
	}
	if h.snapshot()[2].Inspection == nil {
		t.Fatal("Trimming a view modified the retained history")
	}
}
