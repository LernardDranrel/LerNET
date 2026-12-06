package physical

import (
	"testing"

	"github.com/sagernet/sing-box/adapter"
	"golang.org/x/sys/windows"
)

type boundManager struct {
	adapter.NetworkManager
	name  string
	index int
}

func TestEthernetProfileRequiresAnUnambiguousObservation(t *testing.T) {
	id := windows.GUID{Data1: 1}
	for _, observations := range [][]string{{"office", "guest", "office"}, {"office", "", "office"}, {"", "office"}} {
		profiles := make(map[windows.GUID]networkProfile)
		for _, p := range observations {
			mergeProfile(profiles, id, networkProfile{id: p})
		}
		if profiles[id].id != "" {
			t.Fatalf("treated %v as one trusted profile", observations)
		}
	}
	profiles := make(map[windows.GUID]networkProfile)
	mergeProfile(profiles, id, networkProfile{id: "office"})
	mergeProfile(profiles, id, networkProfile{id: "office"})
	if profiles[id].id != "office" {
		t.Fatal("two links to the same network lost their common identity")
	}
}

func (b boundManager) LerNETBoundUnderlay() (string, int) { return b.name, b.index }

func TestBoundUplinkKeepsOfficeWhenWiFiAppears(t *testing.T) {
	bound := boundManager{name: "Ethernet 1", index: 3}
	links := []hardwareInterface{
		{facts: adapter.LerNETPhysical{Name: "Wi-Fi", Index: 2, Transport: "wifi"}, up: true},
		{facts: adapter.LerNETPhysical{Name: "Ethernet 1", Index: 3, Transport: "ethernet"}, up: true},
	}
	if got := selectHardware(links, bound); got == nil || got.facts.Transport != "ethernet" {
		t.Fatal("picked available Wi-Fi over bound Ethernet")
	}
	links[1].up = false
	if got := selectHardware(links, bound); got != nil {
		t.Fatal("guessed another network after bound interface disappeared")
	}
	bound.name, bound.index = "Wi-Fi", 2
	if got := selectHardware(links, bound); got == nil || got.facts.Transport != "wifi" {
		t.Fatal("did not follow new binding")
	}
}

func TestUnboundDefaultUplinkRequiresAgreement(t *testing.T) {
	wired, wifi := &hardwareInterface{up: true}, &hardwareInterface{up: true}
	v4, v6 := defaultCandidates{}, defaultCandidates{}
	if uniqueUplink(v4, v6) != nil {
		t.Fatal("guessed without a default")
	}
	v4.consider(wired, 10)
	v4.consider(wifi, 20)
	if uniqueUplink(v4, v6) != wired {
		t.Fatal("one preferred IPv4 uplink was lost")
	}
	v6.consider(wifi, 10)
	if uniqueUplink(v4, v6) != nil {
		t.Fatal("IPv4 and IPv6 disagree")
	}
	v6.consider(wired, 5)
	v6.consider(wired, 5)
	if uniqueUplink(v4, v6) != wired {
		t.Fatal("both IP families selected the same hardware")
	}
	v4.consider(wifi, 10)
	if uniqueUplink(v4, v6) != nil {
		t.Fatal("tied physical defaults should be unknown")
	}
	v4.consider(wired, 2)
	if uniqueUplink(v4, v6) != wired {
		t.Fatal("strictly better route did not break previous tie")
	}
	if uniqueUplink(defaultCandidates{}, v6) != wired {
		t.Fatal("one preferred IPv6 uplink was lost")
	}
}
