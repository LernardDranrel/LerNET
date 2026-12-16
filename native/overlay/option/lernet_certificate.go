package option

// LerNETCertificate keeps the Hysteria 2 URI's whole-leaf fingerprint separate
// from sing-box's public-key hashes. PinOnly requires an explicit opt-in.
type LerNETCertificate struct {
	SHA256  string `json:"sha256"`
	PinOnly bool   `json:"pin_only,omitempty"`
}
