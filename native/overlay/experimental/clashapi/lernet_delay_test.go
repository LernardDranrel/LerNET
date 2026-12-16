package clashapi

import (
	"context"
	"encoding/json"
	"encoding/pem"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"sync/atomic"
	"testing"

	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/common/certificate"
	"github.com/sagernet/sing-box/common/urltest"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing/common/logger"
	M "github.com/sagernet/sing/common/metadata"
	N "github.com/sagernet/sing/common/network"
	"github.com/sagernet/sing/service"
)

type delayTestExit struct {
	N.Dialer
	address string
}

func (d delayTestExit) Type() string           { return "loopback" }
func (d delayTestExit) Tag() string            { return "local-check" }
func (d delayTestExit) Network() []string      { return []string{"tcp"} }
func (d delayTestExit) Dependencies() []string { return nil }
func (d delayTestExit) DialContext(ctx context.Context, network string, destination M.Socksaddr) (net.Conn, error) {
	if network != "tcp" || destination.String() != d.address {
		return nil, fmt.Errorf("outside test loopback: %v", destination)
	}
	return d.Dialer.DialContext(ctx, network, destination)
}

type delayTestManager struct{ adapter.OutboundManager }

func (delayTestManager) Outbounds() []adapter.Outbound { return nil }

// Exercise the Windows control handler without starting a core, creating a
// device or binding any network interface except the ephemeral TLS loopback.
func TestLerNETProxyDelayUsesActiveTrustAndRespectsCancellation(t *testing.T) {
	var seen atomic.Int32
	peer := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != "HEAD" || r.URL.Path != "/health" {
			t.Errorf("unexpected probe %s %s", r.Method, r.URL.Path)
		}
		seen.Add(1)
		w.WriteHeader(http.StatusNoContent)
	}))
	peer.Config.ErrorLog = log.New(io.Discard, "", 0)
	peer.StartTLS()
	defer peer.Close()
	exit := delayTestExit{N.SystemDialer, peer.Listener.Addr().String()}
	handler := &Server{outbound: delayTestManager{}, urlTestHistory: urltest.NewHistoryStorage()}
	check := func(ctx context.Context, trust bool, code int) {
		t.Helper()
		options := option.CertificateOptions{Store: "none"}
		if trust {
			leaf := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: peer.Certificate().Raw})
			options.Certificate = []string{string(leaf)}
		}
		store, err := certificate.NewStore(context.Background(), logger.NOP(), options)
		if err != nil {
			t.Fatal(err)
		}
		defer store.Close()
		handler.ctx = service.ContextWith[adapter.CertificateStore](context.Background(), store)
		req := httptest.NewRequest("GET", "/delay?timeout=3000&url="+url.QueryEscape(peer.URL+"/health"), nil)
		req = req.WithContext(context.WithValue(ctx, CtxKeyProxy, exit))
		reply := httptest.NewRecorder()
		getProxyDelay(handler)(reply, req)
		if reply.Code != code {
			t.Fatalf("status %d, want %d: %s", reply.Code, code, reply.Body.String())
		}
		if code == http.StatusServiceUnavailable {
			var failure HTTPError
			if json.Unmarshal(reply.Body.Bytes(), &failure) != nil || failure.Message != "certificate verification failed" {
				t.Fatalf("unexpected public failure: %s", reply.Body.String())
			}
		}
		last := handler.urlTestHistory.LoadURLTestHistory(exit.Tag())
		if code == http.StatusOK {
			var body struct{ Delay int }
			if json.Unmarshal(reply.Body.Bytes(), &body) != nil || body.Delay <= 0 || last == nil || body.Delay != int(last.Delay) {
				t.Fatalf("invalid latency or history: %s", reply.Body.String())
			}
		} else if last != nil {
			t.Fatal("an unsuccessful check left a positive measurement")
		}
	}
	ctx := context.Background()
	check(ctx, false, http.StatusServiceUnavailable)
	check(ctx, true, http.StatusOK)
	cancelled, cancel := context.WithCancel(ctx)
	cancel()
	check(cancelled, true, http.StatusGatewayTimeout)
	check(ctx, true, http.StatusOK)
	check(ctx, false, http.StatusServiceUnavailable)
	if seen.Load() != 2 {
		t.Fatalf("received %d requests, want 2", seen.Load())
	}
}
