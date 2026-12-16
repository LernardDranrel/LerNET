package hysteria2

import (
	"crypto/sha256"
	"crypto/subtle"
	"crypto/tls"
	"encoding/hex"
	"errors"

	boxTLS "github.com/sagernet/sing-box/common/tls"
	"github.com/sagernet/sing-box/option"
)

var (
	errInvalidCertificatePin = errors.New("invalid Hysteria 2 certificate fingerprint")
	errIncompatiblePin       = errors.New("certificate pin conflicts with TLS verification settings")
	errCertificateMismatch   = errors.New("server certificate fingerprint mismatch")
)

// Bind the check to the per-outbound Go TLS config before QUIC acquires it.
// Never put insecure=true in portable JSON for a pinned, self-signed peer.
// Reject alternate verifiers instead of replacing their trust decisions.
func bindLerNETCertificate(config boxTLS.Config, pin *option.LerNETCertificate) error {
	if pin == nil {
		return nil
	}
	if len(pin.SHA256) != 2*sha256.Size {
		return errInvalidCertificatePin
	}
	expected, err := hex.DecodeString(pin.SHA256)
	if err != nil {
		return errInvalidCertificatePin
	}
	client, ok := config.(*boxTLS.STDClientConfig)
	if !ok || client == nil {
		return errIncompatiblePin
	}
	std, err := client.STDConfig()
	if err != nil || std == nil || std.InsecureSkipVerify || std.VerifyConnection != nil || std.VerifyPeerCertificate != nil {
		return errIncompatiblePin
	}
	// Unlike VerifyPeerCertificate, VerifyConnection also runs on resumptions.
	std.VerifyConnection = func(state tls.ConnectionState) error {
		if len(state.PeerCertificates) == 0 || state.PeerCertificates[0] == nil || len(state.PeerCertificates[0].Raw) == 0 {
			return errCertificateMismatch
		}
		sum := sha256.Sum256(state.PeerCertificates[0].Raw)
		if subtle.ConstantTimeCompare(sum[:], expected) != 1 {
			return errCertificateMismatch
		}
		return nil
	}
	// By default normal chain and hostname validation must also succeed.
	std.InsecureSkipVerify = pin.PinOnly
	return nil
}
