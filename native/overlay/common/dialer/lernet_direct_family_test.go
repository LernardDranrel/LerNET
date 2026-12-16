package dialer

import (
	"encoding/json"
	"net/netip"
	"testing"
)

func TestDirectFamiliesExcludeOwnDownAndLinkLocalRoutes(t *testing.T) {
	routes := []lernetRouteCandidate{
		{prefix: netip.MustParsePrefix("::/1"), index: 1, guid: "own", up: true, owned: true},
		{prefix: netip.MustParsePrefix("::/0"), index: 2, guid: "down"},
		{prefix: netip.MustParsePrefix("fe80::/64"), index: 3, guid: "eth", up: true},
		{prefix: netip.MustParsePrefix("ff00::/8"), index: 3, guid: "eth", up: true},
	}
	if got := routedFamily(routes, true); got != "unavailable" {
		t.Fatal(got)
	}
	routes = append(routes, lernetRouteCandidate{prefix: netip.MustParsePrefix("fd00:20::/48"), index: 3, guid: "corp", up: true})
	if got := routedFamily(routes, true); got != "limited" {
		t.Fatal(got)
	}
	routes = append(routes, lernetRouteCandidate{prefix: netip.MustParsePrefix("::/0"), index: 3, guid: "eth", up: true})
	if got := routedFamily(routes, true); got != "available" {
		t.Fatal(got)
	}
}

func TestDirectSplitDefaultRequiresBothDistinctHalves(t *testing.T) {
	for _, ipv6 := range []bool{false, true} {
		first, second := "0.0.0.0/1", "128.0.0.0/1"
		if ipv6 {
			first, second = "::/1", "8000::/1"
		}
		candidate := func(cidr string) lernetRouteCandidate {
			return lernetRouteCandidate{prefix: netip.MustParsePrefix(cidr), index: 3, guid: "eth", up: true}
		}
		ignored := candidate(second)
		ignored.owned = true
		partial := []lernetRouteCandidate{candidate(first), candidate(first), ignored}
		if got := routedFamily(partial, ipv6); got != "limited" {
			t.Errorf("%s duplicated alongside the owned tunnel: %s", first, got)
		}
		if got := routedFamily([]lernetRouteCandidate{candidate(second)}, ipv6); got != "limited" {
			t.Errorf("%s alone: %s", second, got)
		}
		if got := routedFamily(append(partial, candidate(second)), ipv6); got != "available" {
			t.Errorf("both halves for %s: %s", first, got)
		}
	}
}

func TestNoRouteErrorNamesDestinationFamily(t *testing.T) {
	for _, sample := range []struct{ address, code string }{
		{"192.0.2.1", "system_route_ipv4_unavailable"}, {"2001:db8::1", "system_route_ipv6_unavailable"},
	} {
		_, err := selectLerNETSystemRoute(netip.MustParseAddr(sample.address), nil)
		if err == nil || err.Error() != sample.code {
			t.Fatalf("%s: %v", sample.address, err)
		}
	}
}

func TestAndroidSourceAddressesDoNotProveInternetRoutes(t *testing.T) {
	facts := unknownDirectFamilies("platform_underlay_addresses")
	facts.recordAddresses([]netip.Prefix{{}})
	if facts.Addresses != nil || facts.IPv4 != "unknown" || facts.IPv6 != "unknown" {
		t.Fatal("a missing snapshot became evidence of absence")
	}
	addresses := []netip.Prefix{netip.MustParsePrefix("192.0.2.3/24"), netip.MustParsePrefix("fe80::1/64")}
	facts.recordAddresses(addresses)
	if facts.IPv6 != "unavailable" || facts.IPv4 != "unknown" || facts.Addresses == nil ||
		!facts.Addresses.IPv4 || facts.Addresses.IPv6 {
		t.Fatal("address capability overclaimed")
	}
	body, err := json.Marshal(facts)
	if err != nil {
		t.Fatal(err)
	}
	var message map[string]any
	if err := json.Unmarshal(body, &message); err != nil {
		t.Fatal(err)
	}
	values, ok := message["source_addresses"].(map[string]any)
	if !ok || values["ipv4"] != true || values["ipv6"] != false {
		t.Fatalf("lost source address evidence: %s", body)
	}
	before := facts.Addresses
	addresses = append(addresses, netip.MustParsePrefix("2001:db8::1/64"))
	facts.recordAddresses(addresses)
	if facts.IPv6 != "unknown" || !facts.Addresses.IPv6 || before.IPv6 {
		t.Fatal("IPv6 source claimed reachability or mutated an earlier snapshot")
	}
}
