package physical

import (
	"encoding/json"
	"strings"
	"sync/atomic"

	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/option"
)

type Source interface {
	Current(adapter.NetworkManager) adapter.LerNETPhysical
}

// Android's platform monitor publishes the facts and native interface index
// together. A delayed or cleared observation can never match another uplink.
var published atomic.Pointer[adapter.LerNETPhysical]

func Publish(raw string) {
	var state adapter.LerNETPhysical
	if json.Unmarshal([]byte(raw), &state) != nil || state.Index < 1 ||
		(state.Transport != "wifi" && state.Transport != "ethernet" && state.Transport != "cellular") {
		published.Store(nil)
		return
	}
	published.Store(&state)
}

func readPublished(index int) adapter.LerNETPhysical {
	if state := published.Load(); state != nil && state.Index == index {
		return *state
	}
	return adapter.LerNETPhysical{}
}

func Matches(condition option.LerNETNetworkCondition, current adapter.LerNETPhysical) bool {
	if condition.Transport == "" || condition.Transport != current.Transport {
		return false
	}
	return (condition.SSID == "" || condition.SSID == current.SSID) &&
		(condition.Adapter == "" || equalAdapter(condition.Adapter, current.Adapter)) &&
		(condition.Profile == "" || (current.Profile != "" && strings.EqualFold(strings.Trim(condition.Profile, "{}"), strings.Trim(current.Profile, "{}")))) &&
		(condition.SIMSlot == 0 || condition.SIMSlot == current.SIMSlot) &&
		(condition.Subscription == "" || condition.Subscription == current.Subscription)
}

func equalAdapter(want, got string) bool {
	// Windows interface GUIDs are case-insensitive; Android interface names
	// are case-sensitive. Braces are presentation only for a valid GUID.
	if isGUID(want) && isGUID(got) {
		return strings.EqualFold(strings.Trim(want, "{}"), strings.Trim(got, "{}"))
	}
	return want == got
}

func isGUID(value string) bool {
	value = strings.Trim(value, "{}")
	if len(value) != 36 {
		return false
	}
	for i, c := range value {
		switch i {
		case 8, 13, 18, 23:
			if c != '-' {
				return false
			}
		default:
			if !((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')) {
				return false
			}
		}
	}
	return true
}
