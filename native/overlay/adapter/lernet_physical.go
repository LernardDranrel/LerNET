package adapter

// LerNETPhysical is a single observation of a single physical uplink.
// Empty values denote facts the platform could not establish.
type LerNETPhysical struct {
	Transport    string `json:"transport,omitempty"`
	SSID         string `json:"ssid,omitempty"`
	Adapter      string `json:"adapter,omitempty"`
	Profile      string `json:"profile,omitempty"`
	SIMSlot      int    `json:"sim_slot,omitempty"`
	Subscription string `json:"subscription,omitempty"`
	Index        int    `json:"index,omitempty"`
	Name         string `json:"name,omitempty"`
	ProfileName  string `json:"profile_name,omitempty"`
}
