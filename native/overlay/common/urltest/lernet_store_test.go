package urltest

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/pem"
	"errors"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"sync/atomic"
	"syscall"
	"testing"
	"time"

	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/common/certificate"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing/common/logger"
	N "github.com/sagernet/sing/common/network"
	"github.com/sagernet/sing/service"
)

func testProbeInstance(t *testing.T, server *httptest.Server) context.Context {
	t.Helper()
	ctx := context.Background()
	options := option.CertificateOptions{Store: "none"}
	if server != nil {
		leaf := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: server.Certificate().Raw})
		options.Certificate = []string{string(leaf)}
	}
	store, err := certificate.NewStore(ctx, logger.NOP(), options)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = store.Close() })
	return service.ContextWith[adapter.CertificateStore](ctx, store)
}

func TestLerNETDelayUsesOnlyThisInstancesCertificates(t *testing.T) {
	var seen atomic.Int32
	server := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodHead || r.URL.Path != "/check" {
			t.Errorf("unexpected probe %s %s", r.Method, r.URL.Path)
		}
		seen.Add(1)
		w.WriteHeader(http.StatusNoContent)
	}))
	server.Config.ErrorLog = log.New(io.Discard, "", 0)
	server.StartTLS()
	defer server.Close()
	allowed := testProbeInstance(t, server)
	refused := testProbeInstance(t, nil)
	// A pre-existing registry must not retain an earlier instance's leaf.
	for _, request := range []context.Context{context.Background(), service.ContextWithDefaultRegistry(context.Background())} {
		for _, instance := range []context.Context{refused, allowed, refused} {
			delay, err := URLTestForInstance(request, instance, server.URL+"/check", N.SystemDialer)
			if instance == allowed {
				if err != nil || delay == 0 {
					t.Fatalf("trusted response delay=%d error=%v", delay, err)
				}
			} else {
				var unknown x509.UnknownAuthorityError
				if !errors.As(err, &unknown) || DelayFailure(err) != "certificate verification failed" {
					t.Fatalf("untrusted peer: %v", err)
				}
			}
			if adapter.RootPoolFromContext(request) != nil {
				t.Fatal("the control request kept a certificate store")
			}
		}
	}
	if seen.Load() != 2 {
		t.Fatalf("received %d requests, want 2", seen.Load())
	}
}

func TestLerNETDelayCancelsAnInFlightHTTPSRequest(t *testing.T) {
	started := make(chan struct{})
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		close(started)
		select {
		case <-r.Context().Done():
		case <-time.After(5 * time.Second):
			t.Error("client did not release its probe connection")
		}
	}))
	defer server.Close()
	instance := testProbeInstance(t, server)
	call, cancel := context.WithCancel(context.Background())
	defer cancel()
	finished := make(chan error, 1)
	go func() {
		_, err := URLTestForInstance(call, instance, server.URL, N.SystemDialer)
		finished <- err
	}()
	select {
	case <-started:
	case err := <-finished:
		t.Fatalf("probe ended before HEAD: %v", err)
	case <-time.After(5 * time.Second):
		t.Fatal("missing HEAD")
	}
	cancel()
	select {
	case err := <-finished:
		if !errors.Is(err, context.Canceled) {
			t.Fatalf("unexpected result after cancellation: %v", err)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("request cancellation did not reach the probe")
	}
}

func TestLerNETDelayFailureDoesNotExposeRequestData(t *testing.T) {
	for _, test := range []struct {
		err  error
		want string
	}{
		{context.DeadlineExceeded, "i/o timeout"},
		{context.Canceled, "context canceled"},
		{&net.DNSError{Name: "private.example"}, "dns lookup failed"},
		{tls.RecordHeaderError{}, "tls handshake failed"},
		{&net.OpError{Op: "dial", Err: syscall.ECONNREFUSED}, "connection refused"},
		{&net.OpError{Op: "dial", Err: io.ErrShortWrite}, "dial failed"},
		{syscall.ENETUNREACH, "network is unreachable"},
		{syscall.ECONNRESET, "connection interrupted"},
		{errors.New("certificate timeout in arbitrary text"), "request failed"},
	} {
		wrapped := &url.Error{Op: "Head", URL: "https://timeout.example/private-token", Err: test.err}
		if result := DelayFailure(wrapped); result != test.want {
			t.Errorf("%T: want %q, got %q", test.err, test.want, result)
		}
	}
}
