package hysteria2

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/hex"
	"encoding/json"
	"errors"
	"math/big"
	"net"
	"strings"
	"testing"
	"time"

	"github.com/sagernet/quic-go"
	boxTLS "github.com/sagernet/sing-box/common/tls"
	"github.com/sagernet/sing-box/option"
	qtls "github.com/sagernet/sing-quic"
	"github.com/sagernet/sing/common/logger"
)

func testLerNETLeaf(t *testing.T, key *ecdsa.PrivateKey, serial int64) (*x509.Certificate, string) {
	t.Helper()
	cert := x509.Certificate{
		SerialNumber: big.NewInt(serial),
		DNSNames:     []string{"pinned.example"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	raw, err := x509.CreateCertificate(rand.Reader, &cert, &cert, &key.PublicKey, key)
	if err != nil {
		t.Fatal(err)
	}
	leaf, err := x509.ParseCertificate(raw)
	if err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256(raw)
	return leaf, hex.EncodeToString(sum[:])
}

func TestLerNETCertificatePinQUIC(t *testing.T) {
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	leaf, pin := testLerNETLeaf(t, key, 1)
	_, replacement := testLerNETLeaf(t, key, 2)
	keyHash := sha256.Sum256(leaf.RawSubjectPublicKeyInfo)
	server, err := quic.ListenAddr("127.0.0.1:0", &tls.Config{
		Certificates: []tls.Certificate{{Certificate: [][]byte{leaf.Raw}, PrivateKey: key}},
		NextProtos:   []string{"h3"},
	}, nil)
	if err != nil {
		t.Fatal(err)
	}
	defer server.Close()
	for _, tc := range []struct {
		name, fingerprint                    string
		pinOnly, trusted, otherName, success bool
	}{
		{"trust-and-pin", pin, false, true, false, true},
		{"pin-alone", pin, true, false, true, true},
		{"untrusted", pin, false, false, false, false},
		{"wrong-name", pin, false, true, true, false},
		{"same-key-other-certificate", replacement, false, true, false, false},
		{"wrong-pin-no-ca", replacement, true, false, false, false},
		{"public-key-is-not-the-leaf", hex.EncodeToString(keyHash[:]), true, false, false, false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()
			name := "pinned.example"
			if tc.otherName {
				name = "other.example"
			}
			client, err := boxTLS.NewClient(ctx, logger.NOP(), name, option.OutboundTLSOptions{Enabled: true})
			if err != nil {
				t.Fatal(err)
			}
			client.SetNextProtos([]string{"h3"})
			std, err := client.STDConfig()
			if err != nil {
				t.Fatal(err)
			}
			std.RootCAs = x509.NewCertPool()
			if tc.trusted {
				std.RootCAs.AddCert(leaf)
			}
			if err = bindLerNETCertificate(client, &option.LerNETCertificate{SHA256: tc.fingerprint, PinOnly: tc.pinOnly}); err != nil {
				t.Fatal(err)
			}
			// A clone is used by some transports. Missing evidence must never pass a resumed handshake.
			cloned := client.Clone()
			clone, err := cloned.STDConfig()
			if err != nil || clone.VerifyConnection == nil || !errors.Is(clone.VerifyConnection(tls.ConnectionState{DidResume: true}), errCertificateMismatch) {
				t.Fatal("lost certificate requirement on clone or resumption")
			}
			local := &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)}
			socket, err := net.DialUDP("udp4", local, server.Addr().(*net.UDPAddr))
			if err != nil {
				t.Fatal(err)
			}
			defer socket.Close()
			conn, err := qtls.Dial(ctx, socket, cloned, &quic.Config{})
			if err == nil {
				_ = conn.CloseWithError(0, "")
			}
			if (err == nil) != tc.success || ctx.Err() != nil {
				t.Fatalf("unexpected handshake: %v", err)
			}
			if tc.fingerprint != pin && (err == nil || !strings.Contains(err.Error(), errCertificateMismatch.Error())) {
				t.Fatalf("mismatch not reported: %v", err)
			}
			if err != nil && (strings.Contains(err.Error(), pin) || strings.Contains(err.Error(), tc.fingerprint)) {
				t.Fatal("certificate digest leaked in handshake error")
			}
		})
	}
}

func TestLerNETCertificatePinValidation(t *testing.T) {
	ctx := context.Background()
	const body = `{"server":"peer.example","server_port":443,"tls":{"enabled":true},"lernet_certificate":{"sha256":"invalid","pin_only":true}}`
	var options option.Hysteria2OutboundOptions
	if err := json.Unmarshal([]byte(body), &options); err != nil {
		t.Fatal(err)
	}
	if options.LerNETCertificate == nil || !options.LerNETCertificate.PinOnly || options.TLS == nil {
		t.Fatal("lost certificate settings during import")
	}
	if _, err := NewOutbound(ctx, nil, logger.NOP(), "test", options); !errors.Is(err, errInvalidCertificatePin) {
		t.Fatalf("invalid pin reached the dialer: %v", err)
	}
	regular, err := boxTLS.NewClient(ctx, logger.NOP(), options.Server, *options.TLS)
	if err != nil {
		t.Fatal(err)
	}
	if err = bindLerNETCertificate(regular, nil); err != nil {
		t.Fatal(err)
	}
	std, err := regular.STDConfig()
	if err != nil || std.InsecureSkipVerify || std.VerifyConnection != nil {
		t.Fatal("unrelated config changed")
	}
	options.LerNETCertificate.SHA256 = strings.Repeat("x", 64)
	if !errors.Is(bindLerNETCertificate(regular, options.LerNETCertificate), errInvalidCertificatePin) {
		t.Fatal("malformed hex accepted")
	}
	options.LerNETCertificate.SHA256 = strings.Repeat("ab", 32)
	options.TLS.Insecure = true
	if _, err := NewOutbound(ctx, nil, logger.NOP(), "test", options); !errors.Is(err, errIncompatiblePin) {
		t.Fatalf("incompatible trust modes accepted: %v", err)
	}
}
