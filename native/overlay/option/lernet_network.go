package option

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"unicode"
	"unicode/utf8"
)

// LerNETNetworkCondition describes the physical uplink carrying data for the
// device. Every supplied identifier must belong to that same uplink.
type LerNETNetworkCondition struct {
	Transport    string `json:"transport"`
	SSID         string `json:"ssid,omitempty"`
	Adapter      string `json:"adapter,omitempty"`
	Profile      string `json:"profile,omitempty"`
	SIMSlot      int    `json:"sim_slot,omitempty"`
	Subscription string `json:"subscription,omitempty"`
}

// A nil pointer normally represents an omitted JSON property. Explicit null
// cannot be allowed to silently turn a conditional route into an unconditional one.
func validateLerNETNetworkField(data []byte) error {
	if !bytes.Contains(data, []byte("null")) {
		return nil
	}
	var raw struct {
		Selector json.RawMessage `json:"lernet_network"`
	}
	if err := json.Unmarshal(data, &raw); err != nil {
		return err
	}
	if bytes.Equal(bytes.TrimSpace(raw.Selector), []byte("null")) {
		return errors.New("lernet_network requires a physical network selector")
	}
	return nil
}

func (c LerNETNetworkCondition) Validate() error {
	if !utf8.ValidString(c.SSID) || len(c.SSID) > 32 || strings.IndexFunc(c.SSID, unicode.IsControl) >= 0 {
		return errors.New("invalid Wi-Fi SSID")
	}
	for _, field := range []string{c.Adapter, c.Profile, c.Subscription} {
		if field != "" && (strings.TrimSpace(strings.Trim(strings.TrimSpace(field), "{}")) == "" || strings.IndexFunc(field, unicode.IsControl) >= 0) {
			return errors.New("invalid physical network identifier")
		}
	}
	switch c.Transport {
	case "wifi":
		if c.SIMSlot != 0 || c.Subscription != "" || c.Adapter != "" || c.Profile != "" {
			return errors.New("Wi-Fi selectors support SSID only")
		}
	case "cellular":
		if c.SSID != "" || c.Profile != "" || c.Adapter != "" || c.SIMSlot < 0 || uint64(c.SIMSlot) > (1<<31)-1 {
			return errors.New("invalid cellular network selectors")
		}
	case "ethernet":
		if c.SSID != "" || c.SIMSlot != 0 || c.Subscription != "" {
			return errors.New("invalid Ethernet network selectors")
		}
	default:
		return fmt.Errorf("unknown physical transport %q", c.Transport)
	}
	return nil
}

func (c *LerNETNetworkCondition) UnmarshalJSON(data []byte) error {
	type fields LerNETNetworkCondition
	var decoded fields
	decoder := json.NewDecoder(bytes.NewReader(data))
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(&decoded); err != nil {
		return err
	}
	var provided map[string]json.RawMessage
	if err := json.Unmarshal(data, &provided); err != nil {
		return err
	}
	for field := range provided {
		switch field {
		case "transport", "ssid", "adapter", "profile", "sim_slot", "subscription":
		default:
			return fmt.Errorf("unknown physical network selector %s", field)
		}
	}
	for _, field := range []string{"ssid", "adapter", "profile", "subscription"} {
		if raw, ok := provided[field]; ok {
			var value string
			if json.Unmarshal(raw, &value) != nil || value == "" || (field != "ssid" && strings.TrimSpace(value) == "") {
				return fmt.Errorf("missing physical network selector %s", field)
			}
		}
	}
	if _, ok := provided["sim_slot"]; ok && decoded.SIMSlot < 1 {
		return errors.New("SIM slots start at 1")
	}
	*c = LerNETNetworkCondition(decoded)
	return c.Validate()
}
