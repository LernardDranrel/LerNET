package expert

import (
	"context"
	"testing"
	"time"

	M "github.com/sagernet/sing/common/metadata"
)

func TestLerNETExplicitSleepRetiresProbesOnlyOnAnIdleExit(t *testing.T) {
	provider := &acceptanceProvider{release: make(chan struct{})}
	close(provider.release)
	gate := acceptanceGate(provider)
	gate.phase = "ready"
	gate.lastActivity = time.Now().Add(-time.Hour)
	defer gate.Close()
	probe := context.WithValue(context.Background(), probeContextKey{}, true)
	tcp, err := gate.DialContext(probe, "tcp", M.Socksaddr{})
	if err != nil {
		t.Fatal(err)
	}
	defer tcp.Close()
	udp, err := gate.ListenPacket(probe, M.Socksaddr{})
	if err != nil {
		t.Fatal(err)
	}
	defer udp.Close()
	oldGeneration := gate.transportGeneration
	assertCounts := func(user, pending, probes, handles int, state string) {
		t.Helper()
		gate.mu.Lock()
		defer gate.mu.Unlock()
		if gate.active != user || gate.pending != pending || gate.probes != probes || len(gate.handles) != handles || gate.phase != state {
			t.Fatalf("active=%d pending=%d checks=%d handles=%d state=%s", gate.active, gate.pending, gate.probes, len(gate.handles), gate.phase)
		}
	}
	assertCounts(0, 0, 2, 2, "ready")
	// The idle watchdog does not interrupt an ongoing measurement.
	_ = gate.sleep(true)
	assertCounts(0, 0, 2, 2, "ready")
	user, err := gate.DialContext(context.Background(), "tcp", M.Socksaddr{})
	if err != nil {
		t.Fatal(err)
	}
	if gate.sleep(false) == nil {
		t.Fatal("explicit sleep interrupted a user connection")
	}
	assertCounts(1, 0, 2, 3, "ready")
	_ = user.Close()
	gate.mu.Lock()
	gate.pending++
	gate.mu.Unlock()
	if gate.sleep(false) == nil {
		t.Fatal("explicit sleep discarded queued traffic")
	}
	assertCounts(0, 1, 2, 2, "ready")
	gate.mu.Lock()
	gate.pending--
	gate.mu.Unlock()
	if err := gate.sleep(false); err != nil {
		t.Fatalf("service probes prevented a user-requested sleep: %v", err)
	}
	assertCounts(0, 0, 0, 0, "sleeping")
	if gate.recordHealth(ProbeResult{Reason: "timeout"}, 0, oldGeneration) {
		t.Fatal("stale health result accepted while sleeping")
	}
	if err := gate.wake(context.Background()); err != nil {
		t.Fatal(err)
	}
	if gate.recordHealth(ProbeResult{Reason: "timeout"}, 0, oldGeneration) {
		t.Fatal("stale health result accepted after manual wake")
	}
	assertCounts(0, 0, 0, 0, "ready")
}

func TestLerNETExplicitSleepCancelsProbeStillDialling(t *testing.T) {
	provider := &acceptanceProvider{release: make(chan struct{}), blockDial: true}
	close(provider.release)
	gate := acceptanceGate(provider)
	gate.phase = "ready"
	defer gate.Close()
	result := make(chan error, 1)
	go func() {
		ctx := context.WithValue(context.Background(), probeContextKey{}, true)
		_, err := gate.DialContext(ctx, "tcp", M.Socksaddr{})
		result <- err
	}()
	acceptanceAwait(t, "probe entered provider", func() bool {
		gate.mu.Lock()
		defer gate.mu.Unlock()
		return gate.probes == 1 && gate.transportContext != nil
	})
	if err := gate.sleep(false); err != nil {
		t.Fatalf("background dial blocked sleep: %v", err)
	}
	select {
	case err := <-result:
		if err == nil {
			t.Fatal("late probe accepted")
		}
	case <-time.After(750 * time.Millisecond):
		t.Fatal("provider still dialling on a sleeping exit")
	}
	gate.mu.Lock()
	defer gate.mu.Unlock()
	if gate.probes != 0 || gate.active != 0 || len(gate.handles) != 0 || gate.phase != "sleeping" {
		t.Fatal("probe or handle remains after shutdown")
	}
}
