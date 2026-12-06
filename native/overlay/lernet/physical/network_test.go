package physical

import (
	"encoding/json"
	"strings"
	"testing"

	"github.com/sagernet/sing-box/option"
)

func TestPublishedNetworkRevokesStaleInterfaceAndPermission(t *testing.T) {
	t.Cleanup(func() { Publish("{}") })
	Publish(`{"transport":"wifi","ssid":"CompanyOffice","index":12}`)
	office := option.LerNETNetworkCondition{Transport: "wifi", SSID: "CompanyOffice"}
	if !Matches(office, readPublished(12)) || Matches(office, readPublished(13)) {
		t.Fatal("wrong interface correlation")
	}
	Publish(`{"transport":"wifi","index":12}`)
	if Matches(office, readPublished(12)) || !Matches(option.LerNETNetworkCondition{Transport: "wifi"}, readPublished(12)) {
		t.Fatal("redacted wifi did not preserve only its transport")
	}
	for _, invalid := range []string{"{}", "{", `{"transport":"vpn","index":12}`, `{"transport":"wifi","ssid":"CompanyOffice"}`} {
		Publish(invalid)
		if readPublished(12).Transport != "" {
			t.Fatal("unavailable source retained stale identity")
		}
	}
}

func TestNetworkRuleRejectsMalformedSelectors(t *testing.T) {
	for _, raw := range []string{
		`{}`, `{"transport":"vpn"}`, `{"transport":"wifi","adapter":"eth0"}`, `{"transport":"wifi","profile":"office"}`,
		`{"transport":"wifi","ssid":""}`, `{"transport":"wifi","ssid":"line\nfeed"}`,
		`{"transport":"wifi","ssid":"` + strings.Repeat("я", 17) + `"}`,
		`{"transport":"cellular","sim_slot":0}`, `{"transport":"cellular","subscription":null}`,
		`{"transport":"ethernet","adapter":"  "}`, `{"transport":"ethernet","profile":"{}"}`,
		`{"Transport":"ethernet"}`, `{"transport":"cellular","sim_slot":2147483648}`,
	} {
		var selector option.LerNETNetworkCondition
		if err := json.Unmarshal([]byte(raw), &selector); err == nil {
			t.Errorf("accepted %s", raw)
		}
	}
}
