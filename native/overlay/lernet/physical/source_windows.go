package physical

import (
	"errors"
	"sort"
	"strings"
	"unicode/utf8"

	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing/common/winwlanapi"
	"golang.org/x/sys/windows"
	"golang.zx2c4.com/wireguard/windows/tunnel/winipcfg"
)

type Inventory struct {
	Current    adapter.LerNETPhysical   `json:"current"`
	Interfaces []adapter.LerNETPhysical `json:"interfaces"`
}

type hardwareInterface struct {
	facts adapter.LerNETPhysical
	luid  winipcfg.LUID
	guid  windows.GUID
	up    bool
}

func hardware() []hardwareInterface {
	raw, err := winipcfg.GetAdaptersAddresses(windows.AF_UNSPEC, 0)
	if err != nil {
		return nil
	}
	var result []hardwareInterface
	for _, entry := range raw {
		row, err := entry.LUID.Interface()
		if err != nil || row.InterfaceAndOperStatusFlags&winipcfg.IAOSFHardwareInterface == 0 {
			continue
		}
		var transport string
		switch row.Type {
		case winipcfg.IfTypeEthernetCSMACD, winipcfg.IfTypeEthernet3Mbit:
			transport = "ethernet"
		case winipcfg.IfTypeIEEE80211:
			transport = "wifi"
		case winipcfg.IfTypeWwanpp, winipcfg.IfTypeWwanpp2:
			transport = "cellular"
		default:
			continue
		}
		if row.InterfaceGUID == (windows.GUID{}) || row.InterfaceIndex == 0 {
			continue
		}
		result = append(result, hardwareInterface{
			adapter.LerNETPhysical{Transport: transport, Adapter: guidID(row.InterfaceGUID), Index: int(row.InterfaceIndex), Name: entry.FriendlyName()},
			entry.LUID, row.InterfaceGUID, row.OperStatus == winipcfg.IfOperStatusUp,
		})
	}
	sort.Slice(result, func(i, j int) bool { return result[i].facts.Index < result[j].facts.Index })
	return result
}

func guidID(guid windows.GUID) string { return strings.ToLower(strings.Trim(guid.String(), "{}")) }

// Use the measured, bound uplink when the session owns one. A new Wi-Fi
// association does not replace a still-bound Ethernet transport.
func selectHardware(all []hardwareInterface, network adapter.NetworkManager) *hardwareInterface {
	if bound, ok := network.(interface{ LerNETBoundUnderlay() (string, int) }); ok {
		name, index := bound.LerNETBoundUnderlay()
		for i := range all {
			link := &all[i]
			if link.up && link.facts.Index == index && strings.EqualFold(link.facts.Name, name) {
				return link
			}
		}
		return nil
	}
	if network != nil && network.DefaultOptions().BindInterface != "" {
		name := network.DefaultOptions().BindInterface
		for i := range all {
			if all[i].up && strings.EqualFold(all[i].facts.Name, name) {
				return &all[i]
			}
		}
		return nil
	}
	hardwareByID := make(map[winipcfg.LUID]*hardwareInterface)
	for i := range all {
		if all[i].up {
			hardwareByID[all[i].luid] = &all[i]
		}
	}
	var defaults [2]defaultCandidates
	for i, family := range []winipcfg.AddressFamily{windows.AF_INET, windows.AF_INET6} {
		routes, err := winipcfg.GetIPForwardTable2(family)
		if errors.Is(err, windows.ERROR_NOT_SUPPORTED) || errors.Is(err, windows.ERROR_NO_DATA) {
			continue
		}
		if err != nil {
			return nil
		}
		for _, route := range routes {
			link := hardwareByID[route.InterfaceLUID]
			if link == nil || route.DestinationPrefix.PrefixLength != 0 {
				continue
			}
			if route.InterfaceIndex != uint32(link.facts.Index) {
				return nil
			}
			ipInfo, err := route.InterfaceLUID.IPInterface(family)
			if err != nil {
				return nil
			}
			defaults[i].consider(link, uint64(route.Metric)+uint64(ipInfo.Metric))
		}
	}
	return uniqueUplink(defaults[0], defaults[1])
}

type defaultCandidates struct {
	link *hardwareInterface
	cost uint64
	tied bool
}

func (best *defaultCandidates) consider(link *hardwareInterface, cost uint64) {
	switch {
	case best.link == nil || cost < best.cost:
		*best = defaultCandidates{link: link, cost: cost}
	case cost == best.cost && best.link != link:
		best.tied = true
	}
}

// DNS question type and a proxied destination's family do not prove which
// uplink carries the physical connection. Without a verified session binding,
// use only an unambiguous default across the configured IP families.
func uniqueUplink(ipv4, ipv6 defaultCandidates) *hardwareInterface {
	if ipv4.tied || ipv6.tied || (ipv4.link != nil && ipv6.link != nil && ipv4.link != ipv6.link) {
		return nil
	}
	if ipv4.link != nil {
		return ipv4.link
	}
	return ipv6.link
}

func wifiSSID(guid windows.GUID) string {
	handle, err := winwlanapi.OpenHandle()
	if err != nil {
		return ""
	}
	defer winwlanapi.CloseHandle(handle)
	current, err := winwlanapi.QueryCurrentConnection(handle, &guid)
	if err != nil || current.InterfaceState != winwlanapi.InterfaceStateConnected {
		return ""
	}
	ssid := current.AssociationAttributes.SSID
	if ssid.Length > uint32(len(ssid.SSID)) || !utf8.Valid(ssid.SSID[:ssid.Length]) {
		return ""
	}
	return string(ssid.SSID[:ssid.Length])
}

func observe(link hardwareInterface, profiles map[windows.GUID]networkProfile) adapter.LerNETPhysical {
	facts := link.facts
	if !link.up {
		return facts
	}
	if facts.Transport == "wifi" {
		facts.SSID = wifiSSID(link.guid)
	}
	if facts.Transport == "ethernet" {
		network := profiles[link.guid]
		facts.Profile, facts.ProfileName = network.id, network.name
	}
	return facts
}

func Current(network adapter.NetworkManager) adapter.LerNETPhysical {
	link := selectHardware(hardware(), network)
	if link == nil {
		return adapter.LerNETPhysical{}
	}
	if link.facts.Transport == "ethernet" {
		return observe(*link, activeProfiles())
	}
	return observe(*link, nil)
}

func WindowsInventory() Inventory {
	all := hardware()
	current := selectHardware(all, nil)
	profiles := activeProfiles()
	result := Inventory{Interfaces: make([]adapter.LerNETPhysical, 0, len(all))}
	for _, link := range all {
		facts := observe(link, profiles)
		result.Interfaces = append(result.Interfaces, facts)
		if current != nil && link.luid == current.luid {
			result.Current = facts
		}
	}
	return result
}
