package expert

import (
	"bufio"
	"context"
	"crypto/tls"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"testing/synctest"
	"time"

	M "github.com/sagernet/sing/common/metadata"
)

func TestLerNETStableWindow(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		gate := &exitGate{tag: "a", phase: "ready"}
		folder := &folderGate{health: make(map[string]candidateHealth)}
		latency := int64(30)
		success := func() {
			t.Helper()
			if !folder.recordCandidateLocked(gate, ProbeResult{HTTPSLatencyMs: &latency}, 0) {
				t.Fatal("current proof rejected")
			}
		}
		check := func(ok, failed int) {
			t.Helper()
			got := folder.health[gate.tag]
			if got.okCount != ok || got.failCount != failed {
				t.Fatalf("expected %d/%d successes/failures, got %d/%d", ok, failed, got.okCount, got.failCount)
			}
		}
		success()
		time.Sleep(10 * time.Minute)
		folder.failedEpoch(gate.tag, 0)
		time.Sleep(20 * time.Minute)
		success()
		check(2, 1)
		time.Sleep(time.Millisecond)
		success()
		check(2, 1)
		time.Sleep(10 * time.Minute)
		success()
		check(3, 0)
		folder.invalidateNetwork()
		check(0, 0)
	})
}

func stableSelectionFixture(t *testing.T) *folderGate {
	t.Helper()
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	}))
	t.Cleanup(server.Close)
	acceptanceTrustLocalServer(t, server)
	gates := make(map[string]*exitGate)
	for _, tag := range []string{"neighbor", "previous"} {
		base := &acceptanceProvider{release: make(chan struct{})}
		close(base.release)
		gate := acceptanceGate(base)
		gate.tag = tag
		gate.actual = &acceptanceHTTPSProvider{base}
		gates[tag] = gate
		t.Cleanup(func() { _ = gate.Close() })
	}
	return &folderGate{ctx: context.Background(), registry: &gateRegistry{gates: gates}, selected: "previous",
		health: make(map[string]candidateHealth), options: FolderOptions{
			CandidateTags: []string{"neighbor", "previous"}, Selection: "preferred", Strategy: "stable", AutoSwap: true,
			ProbeURL: server.URL, ProbeTimeoutMs: 2000, FirstFlowTimeoutMs: 4000, HealthTTLms: 30000, CooldownMs: 1000, MaxPendingFlows: 10,
		}}
}

func TestLerNETStableRestoresCurrentBeforeNeighbor(t *testing.T) {
	folder := stableSelectionFixture(t)
	folder.invalidateNetwork()
	got, err := folder.selectCandidate(context.Background())
	if err != nil || got != "previous" {
		t.Fatalf("healthy current exit was displaced after handover: %q, %v", got, err)
	}
}

type slowStableExit struct {
	*acceptanceHTTPSProvider
}

func (p *slowStableExit) DialContext(ctx context.Context, network string, destination M.Socksaddr) (net.Conn, error) {
	select {
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-time.After(1100 * time.Millisecond):
		return p.acceptanceHTTPSProvider.DialContext(ctx, network, destination)
	}
}

func TestLerNETStableSlowCurrentIsNotAConfirmedFailure(t *testing.T) {
	folder := stableSelectionFixture(t)
	previous := folder.registry.gates["previous"]
	previous.actual = &slowStableExit{previous.actual.(*acceptanceHTTPSProvider)}
	got, err := folder.choose(context.Background())
	if err != nil || got != previous {
		t.Fatalf("healthy current exit was displaced within the configured HTTPS timeout: %v", err)
	}
}

func TestLerNETStablePrunesIdleRecordsBeforeRanking(t *testing.T) {
	folder := stableSelectionFixture(t)
	folder.selected = ""
	folder.options.AutoSwap = false
	folder.options.PreferredTag = "neighbor"
	now := time.Now()
	old := candidateHealth{}
	for i := 0; i < 10; i++ {
		old.observe(now.Add(-31*time.Minute), true)
	}
	folder.health["neighbor"] = old
	current := candidateHealth{}
	current.observe(now.Add(-time.Minute), true)
	folder.health["previous"] = current
	got, err := folder.selectCandidate(context.Background())
	if err != nil || got != "previous" {
		t.Fatalf("expired success history outweighed a recent positive check: %q, %v", got, err)
	}
}

func TestLerNETStableFirstMissChangesRankWithoutDroppingReadiness(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		base := &acceptanceProvider{release: make(chan struct{})}
		close(base.release)
		gate := acceptanceGate(base)
		gate.actual = &blockingHealthProvider{base, make(chan struct{}), make(chan struct{})}
		defer gate.Close()
		if err := gate.wake(context.Background()); err != nil {
			t.Fatal(err)
		}
		folder := &folderGate{ctx: context.Background(), selected: gate.tag,
			registry: &gateRegistry{gates: map[string]*exitGate{gate.tag: gate}},
			health:   make(map[string]candidateHealth), options: FolderOptions{
				CandidateTags: []string{gate.tag}, Strategy: "stable", FailedChecksBeforeRecovery: 2,
				ProbeURL: "https://health.example.invalid/", ActiveProbeTimeoutMs: 2000, ProbeMinIntervalMs: 3000, ProbeMaxIntervalMs: 7000,
			}}
		ms := int64(40)
		if !folder.recordCandidateLocked(gate, ProbeResult{HTTPSLatencyMs: &ms, transportGeneration: gate.transportGeneration}, 0) {
			t.Fatal("current proof rejected")
		}
		<-folder.checkHealth()
		h := folder.health[gate.tag]
		if h.okCount != 1 || h.failCount != 1 || h.latency != ms || !h.failedUntil.IsZero() {
			t.Fatalf("first miss corrupted availability or score: %+v", h)
		}
	})
}

func TestLerNETStableNetworkChangeReleasesOldAdmission(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		base := &acceptanceProvider{release: make(chan struct{})}
		close(base.release)
		provider := &blockingHealthProvider{base, make(chan struct{}), make(chan struct{})}
		gate := acceptanceGate(base)
		gate.actual = provider
		defer gate.Close()
		folder := &folderGate{ctx: context.Background(), registry: &gateRegistry{gates: map[string]*exitGate{gate.tag: gate}},
			health: make(map[string]candidateHealth), options: FolderOptions{CandidateTags: []string{gate.tag}, Strategy: "stable",
				ProbeURL: "https://health.example.invalid/", ProbeTimeoutMs: 2000, FirstFlowTimeoutMs: 4000, MaxPendingFlows: 10, AutoSwap: true}}
		done := make(chan error, 1)
		go func() {
			_, err := folder.choose(context.Background())
			done <- err
		}()
		synctest.Wait()
		select {
		case <-provider.entered:
		default:
			t.Fatal("candidate never reached probe")
		}
		folder.invalidateNetwork()
		synctest.Wait()
		if folder.selection != nil || folder.pending != 0 {
			t.Error("new traffic would join the previous network's selection")
		}
		select {
		case <-provider.finished:
		default:
			t.Error("old transport still in use")
		}
		if err := <-done; err == nil || err.Error() != "network_changed_during_selection" {
			t.Fatalf("obsolete selection published as %v", err)
		}
		synctest.Wait()
		if got := folder.health[gate.tag]; got.failCount != 0 || !got.failedUntil.IsZero() {
			t.Fatal("network handover counted against the new path")
		}
	})
}

func TestLerNETStableCancelsPeriodicWorkOnHandover(t *testing.T) {
	for _, backup := range []bool{false, true} {
		t.Run(map[bool]string{false: "active", true: "backup"}[backup], func(t *testing.T) {
			synctest.Test(t, func(t *testing.T) {
				base := &acceptanceProvider{release: make(chan struct{})}
				close(base.release)
				provider := &blockingHealthProvider{base, make(chan struct{}), make(chan struct{})}
				gate := acceptanceGate(base)
				gate.actual, gate.limits.Mode = provider, "warm"
				defer gate.Close()
				if err := gate.wake(context.Background()); err != nil {
					t.Fatal(err)
				}
				folder := &folderGate{ctx: context.Background(), selected: gate.tag,
					registry: &gateRegistry{gates: map[string]*exitGate{gate.tag: gate}},
					health:   make(map[string]candidateHealth), options: FolderOptions{
						CandidateTags: []string{gate.tag, "other"}, BackupChecks: true, Strategy: "stable",
						ProbeURL: "https://health.example.invalid/", ProbeTimeoutMs: 2000, ActiveProbeTimeoutMs: 2000,
						ProbeMinIntervalMs: 3000, ProbeMaxIntervalMs: 7000,
					}}
				if backup {
					folder.selected = "other"
					folder.checkBackup()
				} else {
					folder.checkHealth()
				}
				synctest.Wait()
				select {
				case <-provider.entered:
				default:
					t.Fatal("periodic check never reached provider")
				}
				folder.invalidateNetwork()
				synctest.Wait()
				select {
				case <-provider.finished:
				default:
					t.Error("old periodic check still in use")
				}
				if folder.healthChecking || folder.backupChecking || len(folder.health) > 0 || folder.failures != 0 {
					t.Fatal("new network kept previous check or score")
				}
			})
		})
	}
}

func TestLerNETStableFailureNeverPunishesAReplacement(t *testing.T) {
	gate := &exitGate{tag: "a", phase: "ready", transportGeneration: 2}
	folder := &folderGate{health: make(map[string]candidateHealth)}
	folder.failedProbe(gate, ProbeResult{Reason: "timeout", transportGeneration: 1}, 0)
	if len(folder.health) != 0 {
		t.Fatal("retired transport penalized the current exit")
	}
	folder.failedProbe(gate, ProbeResult{Reason: "timeout", transportGeneration: 2}, 0)
	if folder.health[gate.tag].failCount != 1 {
		t.Fatal("current transport failure was not recorded")
	}
}

type oneMissStableExit struct {
	*acceptanceHTTPSProvider
	failNext atomic.Bool
}

func (p *oneMissStableExit) DialContext(ctx context.Context, network string, destination M.Socksaddr) (net.Conn, error) {
	if p.failNext.Swap(false) {
		return nil, context.DeadlineExceeded
	}
	return p.acceptanceHTTPSProvider.DialContext(ctx, network, destination)
}

func TestLerNETStableTransientMissPreservesOpenStreams(t *testing.T) {
	folder := stableSelectionFixture(t)
	folder.options.AutoSwap = false
	folder.options.FailedChecksBeforeRecovery = 2
	gate := folder.registry.gates["previous"]
	provider := &oneMissStableExit{acceptanceHTTPSProvider: gate.actual.(*acceptanceHTTPSProvider)}
	gate.actual = provider
	destination := M.ParseSocksaddr(strings.TrimPrefix(folder.options.ProbeURL, "https://"))
	conn, err := gate.DialContext(context.Background(), "tcp", destination)
	if err != nil {
		t.Fatal(err)
	}
	client := tls.Client(conn, &tls.Config{ServerName: destination.Addr.String()})
	defer client.Close()
	_ = client.SetDeadline(time.Now().Add(4 * time.Second))
	if err = client.Handshake(); err != nil {
		t.Fatal(err)
	}
	generation := gate.transportGeneration
	provider.failNext.Store(true)
	got, err := folder.choose(context.Background())
	if !gate.matchesGeneration(generation) || gate.status().ActiveFlows != 1 {
		t.Fatal("one missed check closed an unrelated active stream")
	}
	if err != nil || got != gate {
		t.Fatalf("single transient miss was not confirmed through the existing transport: %v", err)
	}
	request, err := http.NewRequest(http.MethodGet, folder.options.ProbeURL, nil)
	if err != nil {
		t.Fatal(err)
	}
	if err = request.Write(client); err != nil {
		t.Fatal(err)
	}
	response, err := http.ReadResponse(bufio.NewReader(client), request)
	if err != nil {
		t.Fatalf("ongoing stream no longer transferred HTTPS: %v", err)
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusNoContent {
		t.Fatalf("unexpected HTTPS response %d", response.StatusCode)
	}
	if h := folder.health[gate.tag]; h.okCount != 1 || h.failCount != 1 || !h.failedUntil.IsZero() {
		t.Fatalf("transient miss should remain visible without imposing a cooldown: %+v", h)
	}
}

func TestLerNETStableBoundedWaitLeavesTimeToUseAWorkingBackup(t *testing.T) {
	folder := stableSelectionFixture(t)
	folder.options.FirstFlowTimeoutMs = 1200
	previous := folder.registry.gates["previous"]
	base := previous.actual.(*acceptanceHTTPSProvider).acceptanceProvider
	provider := &blockingHealthProvider{base, make(chan struct{}), make(chan struct{})}
	previous.actual = provider
	ctx, cancel := context.WithTimeout(context.Background(), 1200*time.Millisecond)
	defer cancel()
	got, err := folder.choose(ctx)
	if err != nil || got != folder.registry.gates["neighbor"] || ctx.Err() != nil {
		t.Fatalf("no room for the first flow through a working backup: %v", err)
	}
	select {
	case <-provider.finished:
	case <-time.After(time.Second):
		t.Fatal("abandoned comparison leaked a provider dial")
	}
	folder.mu.Lock()
	defer folder.mu.Unlock()
	if sample := folder.health[previous.tag]; sample.failCount > 0 || !sample.failedUntil.IsZero() {
		t.Fatal("cancelled comparison counted as failure")
	}
}

func TestLerNETStableAdmissionSharesExistingHealthCheck(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		base := &acceptanceProvider{release: make(chan struct{})}
		close(base.release)
		gate := acceptanceGate(base)
		provider := &blockingHealthProvider{base, make(chan struct{}), make(chan struct{})}
		gate.actual = provider
		defer gate.Close()
		if err := gate.wake(context.Background()); err != nil {
			t.Fatal(err)
		}
		folder := &folderGate{ctx: context.Background(), selected: gate.tag,
			registry: &gateRegistry{gates: map[string]*exitGate{gate.tag: gate}},
			health:   make(map[string]candidateHealth), options: FolderOptions{
				CandidateTags: []string{gate.tag}, Strategy: "stable", FailedChecksBeforeRecovery: 2,
				ProbeURL: "https://health.example.invalid/", ProbeTimeoutMs: 2000, FirstFlowTimeoutMs: 4000, MaxPendingFlows: 50,
				ActiveProbeTimeoutMs: 2000, ProbeMinIntervalMs: 3000, ProbeMaxIntervalMs: 7000,
			}}
		done := folder.checkHealth()
		<-provider.entered
		for i := 0; i < 30; i++ {
			go func() { _, _ = folder.choose(context.Background()) }()
		}
		synctest.Wait()
		if folder.pending != 30 || gate.probes != 1 {
			t.Fatalf("expected 30 waiters sharing one probe, got %d/%d", folder.pending, gate.probes)
		}
		folder.invalidateNetwork()
		<-done
		synctest.Wait()
		if folder.pending != 0 || folder.healthChecking || folder.selection != nil || len(folder.health) != 0 {
			t.Fatal("stale waiters or results survived the network change")
		}
	})
}
