package expert

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"errors"
	"net"
	"net/http"
	"net/http/httptest"
	"testing"
	"testing/synctest"
	"time"

	"github.com/sagernet/sing-box/adapter"
	M "github.com/sagernet/sing/common/metadata"
)

// The selector cancels outstanding candidates as soon as the preferred one wins.
// Exercise both cancellation points under a virtual clock, including the workers
// that still run after selectCandidate returns.
func TestLerNETCancelledCandidateIsReadyForImmediateFailover(t *testing.T) {
	for _, stage := range []string{"wake", "probe"} {
		t.Run(stage, func(t *testing.T) {
			synctest.Test(t, func(t *testing.T) {
				base := &acceptanceProvider{release: make(chan struct{})}
				provider := &blockingHealthProvider{base, make(chan struct{}), make(chan struct{})}
				gate := acceptanceGate(base)
				gate.actual = provider
				defer gate.Close()
				if stage == "probe" {
					close(base.release)
				}
				registry := &gateRegistry{gates: map[string]*exitGate{gate.tag: gate}}
				folder := &folderGate{ctx: context.Background(), registry: registry, health: make(map[string]candidateHealth),
					options: FolderOptions{CandidateTags: []string{gate.tag}, ProbeURL: "https://health.example.invalid/",
						ProbeTimeoutMs: 2000, CooldownMs: 60000, AutoSwap: true}}
				ctx, cancel := context.WithCancel(context.Background())
				done := make(chan struct{})
				go func() {
					defer close(done)
					_, _ = folder.selectCandidate(ctx)
				}()
				synctest.Wait()
				if stage == "probe" {
					select {
					case <-provider.entered:
					default:
						t.Fatal("candidate never reached probe")
					}
				} else if base.starts.Load() != 1 {
					t.Fatal("candidate never reached provider wake")
				}
				cancel()
				<-done
				synctest.Wait()
				if stage == "wake" {
					close(base.release)
					synctest.Wait()
				}
				sample := folder.health[gate.tag]
				if sample.failCount != 0 || !sample.failedUntil.IsZero() {
					t.Fatalf("cancelled backup put on cooldown, failures=%d, wait=%s", sample.failCount, time.Until(sample.failedUntil))
				}
				if got := gate.status(); got.Failures != 0 || got.Health != "unknown" {
					t.Fatalf("cancelled backup reported as unhealthy: %+v", got)
				}
			})
		})
	}
}

func TestLerNETEndpointReplyInterruptsFailureStreakWithoutClaimingHealthy(t *testing.T) {
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusServiceUnavailable)
	}))
	defer server.Close()
	roots := x509.NewCertPool()
	roots.AddCert(server.Certificate())
	gate := probeTLSGate(t, roots)
	gate.healthFailures = 1
	folder := &folderGate{ctx: context.Background(), registry: &gateRegistry{gates: map[string]*exitGate{gate.tag: gate}},
		selected: gate.tag, health: make(map[string]candidateHealth), failures: 1, options: FolderOptions{
			CandidateTags: []string{gate.tag}, ProbeURL: server.URL, ProbeTimeoutMs: 1500,
			ActiveProbeTimeoutMs: 1500, FailedChecksBeforeRecovery: 2,
		}}
	folder.checkHealth()
	acceptanceAwait(t, "folder endpoint response", func() bool {
		folder.mu.Lock()
		defer folder.mu.Unlock()
		return !folder.healthChecking
	})
	if got := gate.status(); got.Health != "degraded" || got.Reason != "https_status_503" || got.Failures != 0 || folder.failures != 0 {
		t.Fatalf("endpoint response counted towards recovery: gate=%+v folder=%d", got, folder.failures)
	}
	if _, err := folder.selectCandidate(context.Background()); err == nil {
		t.Fatal("503 cannot qualify a new exit")
	}
	if h := folder.health[gate.tag]; !h.failedUntil.IsZero() || h.failCount > 0 {
		t.Fatal("probe endpoint rejection blacklisted the transport")
	}
}

type rejectingDestination struct {
	*acceptanceHTTPSProvider
}

func (p *rejectingDestination) DialContext(ctx context.Context, network string, destination M.Socksaddr) (net.Conn, error) {
	if destination.Port == 1 {
		return nil, errors.New("destination refused the connection")
	}
	return p.acceptanceHTTPSProvider.DialContext(ctx, network, destination)
}
func (p *rejectingDestination) ListenPacket(context.Context, M.Socksaddr) (net.PacketConn, error) {
	return nil, errors.New("destination does not accept UDP")
}

func TestLerNETOneDestinationFailureDoesNotDropHealthyStreams(t *testing.T) {
	for _, transport := range []string{"tcp", "udp"} {
		t.Run(transport, func(t *testing.T) {
			server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
				w.WriteHeader(http.StatusNoContent)
			}))
			defer server.Close()
			roots := x509.NewCertPool()
			roots.AddCert(server.Certificate())
			gate := probeTLSGate(t, roots)
			actual := &rejectingDestination{gate.actual.(*acceptanceHTTPSProvider)}
			gate.actual = actual
			gate.factory = func() (adapter.Outbound, error) { return actual, nil }
			folder := &folderGate{ctx: context.Background(), registry: &gateRegistry{gates: map[string]*exitGate{gate.tag: gate}},
				health: make(map[string]candidateHealth), options: FolderOptions{
					CandidateTags: []string{gate.tag}, ProbeURL: server.URL, ProbeTimeoutMs: 2000, FirstFlowTimeoutMs: 4000,
					ActiveProbeTimeoutMs: 1500, HealthTTLms: 30000, MaxPendingFlows: 10, CooldownMs: 60000,
				}}
			ctx := context.Background()
			stream, err := folder.DialContext(ctx, "tcp", M.ParseSocksaddr(server.Listener.Addr().String()))
			if err != nil {
				t.Fatal(err)
			}
			defer stream.Close()
			generation := gate.transportGeneration
			refused := M.ParseSocksaddr("127.0.0.1:1")
			if transport == "tcp" {
				_, err = folder.DialContext(ctx, "tcp", refused)
			} else {
				_, err = folder.ListenPacket(ctx, refused)
			}
			if err == nil {
				t.Fatal("expected destination refusal")
			}
			if !gate.matchesGeneration(generation) || gate.status().ActiveFlows != 1 {
				t.Fatalf("one application destination error terminated another flow: %+v", gate.status())
			}
			folder.mu.Lock()
			count := folder.health[gate.tag].failCount
			folder.mu.Unlock()
			if count != 0 {
				t.Fatalf("a healthy member was marked failed %d times", count)
			}
			client := tls.Client(stream, &tls.Config{RootCAs: roots, ServerName: "127.0.0.1"})
			defer client.Close()
			_ = client.SetDeadline(time.Now().Add(2 * time.Second))
			if err := client.Handshake(); err != nil {
				t.Fatalf("established stream was damaged: %v", err)
			}
		})
	}
}

func TestLerNETCancelledRecoveryCannotRetireAnotherFlow(t *testing.T) {
	base := &acceptanceProvider{release: make(chan struct{})}
	close(base.release)
	gate := acceptanceGate(base)
	defer gate.Close()
	if err := gate.wake(context.Background()); err != nil {
		t.Fatal(err)
	}
	generation := gate.transportGeneration
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if err := gate.recoverAt(ctx, generation); !errors.Is(err, context.Canceled) {
		t.Errorf("cancelled recovery: %v", err)
	}
	if !gate.matchesGeneration(generation) || base.closes.Load() != 0 {
		t.Fatal("an already cancelled operation retired the current provider")
	}
}
