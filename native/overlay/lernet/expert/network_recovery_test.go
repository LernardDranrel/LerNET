package expert

import (
	"context"
	"encoding/json"
	"errors"
	"testing"
	"time"

	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/common/dialer"
)

func TestNetworkFactsCannotMoveToANewerEpochOrSurviveAPause(t *testing.T) {
	mux := &switchRouter{}
	s := &Session{running: true, flows: newFlowHistory(4), mux: mux, ack: Ack{InstanceID: "one", InterfaceID: "tun", Revision: 7}}
	s.directFamilies = &directFamilySnapshot{
		at: time.Now().Add(time.Hour), value: dialer.LerNETDirectFamilies{Interface: "old", IPv4: "available"},
		epoch: func() int64 {
			// A physical change races the native read. This sample still belongs to epoch zero.
			return mux.networkEpoch.Add(1) - 1
		},
	}
	read := func() (int64, bool) {
		var status map[string]any
		if err := json.Unmarshal([]byte(s.Status()), &status); err != nil {
			t.Fatal(err)
		}
		return int64(status["network_epoch"].(float64)), status["direct_families"] != nil
	}
	if epoch, present := read(); present && epoch != 0 {
		t.Errorf("a previous route was reported on network %d", epoch)
	}
	s.directFamilies.epoch = mux.networkEpoch.Load
	s.directFamilies.lastEpoch = mux.networkEpoch.Load()
	if epoch, present := read(); !present || epoch != 1 {
		t.Errorf("missing valid snapshot for network %d", epoch)
	}
	s.setNetworkReasonLocked("expert_underlay_unavailable")
	if _, present := read(); present {
		t.Error("old local routes remained visible while network admission was paused")
	}
}

type recoveryRouter struct {
	adapter.Router
	resets int
}

func (r *recoveryRouter) ResetNetwork() { r.resets++ }

func TestNetworkOutageRetainsIngressAndRestoresAdmission(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	router := &recoveryRouter{}
	mux := &switchRouter{Router: router, current: &generation{revision: 7}}
	s := &Session{ctx: ctx, cancel: cancel, mux: mux, running: true, ack: Ack{InstanceID: "owned", InterfaceID: "unchanged", Revision: 7}}
	original := s.ack
	failed := errors.New("expert_capture_route_update_failed")
	if err := s.refreshNetworkLocked("Ethernet", func(string) error { return failed }); !errors.Is(err, failed) {
		t.Fatal(err)
	}
	if !s.running || s.closed || ctx.Err() != nil || s.ack != original {
		t.Fatal("outage destroyed ingress or policy identity")
	}
	if s.networkReason != "expert_capture_route_update_failed" {
		t.Fatal(s.networkReason)
	}
	// TCP, UDP and asynchronous DNS all use this same admission gate.
	if _, _, err := mux.acquireFlow(); err == nil {
		t.Fatal("flow was admitted without a proven path")
	}
	if err := s.refreshNetworkLocked("Ethernet", func(string) error { return nil }); err != nil {
		t.Fatal(err)
	}
	if s.networkReason != "" || mux.networkPaused.Load() || s.ack != original || router.resets != 1 {
		t.Fatal("recovery did not restore same TUN")
	}
	_, release, err := mux.acquireFlow()
	if err != nil {
		t.Fatal(err)
	}
	release()
	// Several consecutive losses remain recoverable, without a retry budget.
	for i := 0; i < 8; i++ {
		s.setNetworkReasonLocked("expert_underlay_unavailable")
	}
	if !s.running || s.closed || ctx.Err() != nil {
		t.Fatal("repeated outages ended session")
	}
}
