package libbox

import "github.com/sagernet/sing-box/lernet/physical"

// SetLerNetPhysicalNetwork publishes the platform's selected non-VPN underlay.
// An empty object revokes the previous observation immediately.
func SetLerNetPhysicalNetwork(raw string) { physical.Publish(raw) }
