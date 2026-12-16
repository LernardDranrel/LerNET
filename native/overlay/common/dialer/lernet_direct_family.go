package dialer

import "net/netip"

// These are local path capabilities, never an Internet reachability verdict.
type LerNETDirectFamilies struct {
	IPv4      string                 `json:"ipv4"`
	IPv6      string                 `json:"ipv6"`
	Source    string                 `json:"source"`
	Interface string                 `json:"interface,omitempty"`
	Addresses *LerNETSourceAddresses `json:"source_addresses,omitempty"`
}

// Absence of the whole object means the active interface could not be inspected.
type LerNETSourceAddresses struct {
	IPv4 bool `json:"ipv4"`
	IPv6 bool `json:"ipv6"`
}

func unknownDirectFamilies(source string) LerNETDirectFamilies {
	return LerNETDirectFamilies{IPv4: "unknown", IPv6: "unknown", Source: source}
}

func routedFamily(routes []lernetRouteCandidate, ipv6 bool) string {
	state := "unavailable"
	var halves uint8
	for _, route := range routes {
		if !route.up || route.owned || route.loopback || route.index <= 0 || route.guid == "" ||
			!route.prefix.IsValid() || route.prefix.Addr().Is6() != ipv6 {
			continue
		}
		switch route.prefix.Bits() {
		case 0:
			return "available"
		case 1:
			// Duplicate low halves are not a default route. A tunnel's own half never qualifies.
			halves |= 1 << (route.prefix.Addr().AsSlice()[0] >> 7)
			if halves == 3 {
				return "available"
			}
			state = "limited"
			continue
		}
		address := route.prefix.Addr()
		if address.IsGlobalUnicast() && !address.IsLinkLocalUnicast() && !address.IsLoopback() {
			state = "limited"
		}
	}
	return state
}

func (e *LerNETDirectFamilies) recordAddresses(addresses []netip.Prefix) {
	var seen bool
	var sources LerNETSourceAddresses
	for _, prefix := range addresses {
		if !prefix.IsValid() {
			continue
		}
		seen = true
		address := prefix.Addr().Unmap()
		if !address.IsGlobalUnicast() || address.IsLinkLocalUnicast() || address.IsLoopback() {
			continue
		}
		if address.Is4() {
			sources.IPv4 = true
		} else {
			sources.IPv6 = true
		}
	}
	if !seen {
		return
	}
	// A source address cannot prove a route. Only absence can rule out this direct path.
	e.Addresses = &sources
	e.IPv4, e.IPv6 = "unknown", "unknown"
	if !sources.IPv4 {
		e.IPv4 = "unavailable"
	}
	if !sources.IPv6 {
		e.IPv6 = "unavailable"
	}
}
