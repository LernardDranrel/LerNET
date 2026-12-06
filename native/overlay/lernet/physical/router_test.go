package physical_test

import (
	"context"
	"io"
	"net"
	"net/netip"
	"strings"
	"testing"
	"time"

	mdns "github.com/miekg/dns"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/dns"
	"github.com/sagernet/sing-box/lernet/physical"
	"github.com/sagernet/sing-box/log"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing-box/route"
	"github.com/sagernet/sing/common/json"
	M "github.com/sagernet/sing/common/metadata"
	N "github.com/sagernet/sing/common/network"
	"github.com/sagernet/sing/service"
)

type underlay struct {
	current adapter.LerNETPhysical
	reads   int
}

func TestExplicitNullNetworkCannotWidenRouteOrDNS(t *testing.T) {
	ctx := service.ExtendContext(context.Background())
	var routeRule option.Rule
	var dnsRule option.DNSRule
	for _, rule := range []any{&routeRule, &dnsRule} {
		if err := json.UnmarshalContext(ctx, []byte(`{"lernet_network":null,"action":"reject"}`), rule); err == nil {
			t.Fatalf("%T widened explicit null into an unconditional rule", rule)
		}
		if err := json.UnmarshalContext(ctx, []byte(`{"action":"reject"}`), rule); err != nil {
			t.Fatal(err)
		}
	}
}

func (u *underlay) Current(adapter.NetworkManager) adapter.LerNETPhysical {
	u.reads++
	return u.current
}

type localExit struct {
	adapter.FlowOutbound
	tag string
}

func (e localExit) Tag() string       { return e.tag }
func (e localExit) Network() []string { return []string{"tcp", "udp"} }
func (e localExit) PreMatchFlow(string, netip.Addr) adapter.PreMatchAction {
	return adapter.PreMatchFlow
}

func (e localExit) NewConnection(_ context.Context, conn net.Conn, _ adapter.InboundContext, onClose N.CloseHandlerFunc) {
	go func() {
		_, err := io.Copy(conn, conn)
		conn.Close()
		if onClose != nil {
			onClose(err)
		}
	}()
}

type exits struct{ adapter.OutboundManager }

func (exits) Outbound(tag string) (adapter.Outbound, bool) { return localExit{tag: tag}, true }

type resolver struct {
	adapter.DNSTransport
	tag string
}

func (s resolver) Type() string        { return "test" }
func (s resolver) Tag() string         { return s.tag }
func (s resolver) OutboundTag() string { return "" }
func (s resolver) Exchange(_ context.Context, question *mdns.Msg) (*mdns.Msg, error) {
	reply := new(mdns.Msg).SetReply(question)
	reply.Answer = []mdns.RR{&mdns.A{Hdr: mdns.RR_Header{Name: question.Question[0].Name, Rrtype: mdns.TypeA, Class: mdns.ClassINET, Ttl: 60}, A: net.ParseIP(map[string]string{"direct": "192.0.2.1", "work": "192.0.2.2", "travel": "192.0.2.3"}[s.tag])}}
	return reply, nil
}
func (s resolver) ExchangeAsync(ctx context.Context, question *mdns.Msg, callback func(*mdns.Msg, error)) {
	callback(s.Exchange(ctx, question))
}

type resolvers struct{ adapter.DNSTransportManager }

func (resolvers) FakeIP() adapter.FakeIPTransport                   { return nil }
func (resolvers) Transport(tag string) (adapter.DNSTransport, bool) { return resolver{tag: tag}, true }
func (resolvers) Default() adapter.DNSTransport                     { return resolver{tag: "travel"} }

// Exercise the live route and DNS rule walkers and real DNS cache. Only the
// physical observation, outbound endpoints and DNS transport are in memory.
// Both routers stay open throughout the handoffs, including a reused query context.
func TestRouteAndDNSFollowOnePhysicalUplink(t *testing.T) {
	source := &underlay{}
	ctx := service.ContextWith[physical.Source](service.ExtendContext(context.Background()), source)
	ctx = service.ContextWith[adapter.DNSTransportManager](ctx, resolvers{})
	ctx = service.ContextWith[adapter.OutboundManager](ctx, exits{})
	factory := log.NewNOPFactory()
	dnsRouter, err := dns.NewRouter(ctx, factory, option.DNSOptions{})
	if err != nil {
		t.Fatal(err)
	}
	service.MustRegister[adapter.DNSRouter](ctx, dnsRouter)
	router := route.NewRouter(ctx, factory, option.RouteOptions{}, option.DNSOptions{})
	service.MustRegister[adapter.Router](ctx, router)
	template := `[
	 {"domain":"git.corp.example","lernet_network":{"transport":"wifi","ssid":"CompanyOffice"},"action":"route","TARGET":"direct"},
	 {"domain":"git.corp.example","lernet_network":{"transport":"ethernet","adapter":"c0ffee00-0000-0000-0000-000000000001","profile":"c0ffee00-0000-0000-0000-000000000002"},"action":"route","TARGET":"direct"},
	 {"domain":"git.corp.example","lernet_network":{"transport":"cellular","subscription":"local:work"},"action":"route","TARGET":"work"},
	 {"domain":"git.corp.example","lernet_network":{"transport":"cellular","sim_slot":2},"action":"route","TARGET":"travel"},
	 {"action":"reject"}
	]`
	var routes []option.Rule
	if err := json.UnmarshalContext(ctx, []byte(strings.ReplaceAll(template, "TARGET", "outbound")), &routes); err != nil {
		t.Fatal(err)
	}
	if err := router.Initialize(routes, nil); err != nil {
		t.Fatal(err)
	}
	var dnsRules []option.DNSRule
	if err := json.UnmarshalContext(ctx, []byte(strings.ReplaceAll(template, "TARGET", "server")), &dnsRules); err != nil {
		t.Fatal(err)
	}
	if err := dnsRouter.Initialize(dnsRules); err != nil {
		t.Fatal(err)
	}
	if err := dnsRouter.Start(adapter.StartStateStart); err != nil {
		t.Fatal(err)
	}
	defer dnsRouter.Close()
	destination := M.ParseSocksaddr("192.0.2.10:443")
	old := adapter.InboundContext{LerNETPhysical: &adapter.LerNETPhysical{Transport: "wifi", SSID: "CompanyOffice"}}
	queryCtx := adapter.WithContext(ctx, &old)
	for _, tc := range []struct {
		network adapter.LerNETPhysical
		tag     string
		answer  string
	}{
		{adapter.LerNETPhysical{Transport: "wifi", SSID: "CompanyOffice"}, "direct", "192.0.2.1"},
		{adapter.LerNETPhysical{Transport: "wifi", SSID: "Guest"}, "block", ""},
		{adapter.LerNETPhysical{Transport: "wifi"}, "block", ""},
		{adapter.LerNETPhysical{Transport: "ethernet", Adapter: "{C0FFEE00-0000-0000-0000-000000000001}", Profile: "C0FFEE00-0000-0000-0000-000000000002"}, "direct", "192.0.2.1"},
		{adapter.LerNETPhysical{Transport: "ethernet", Adapter: "c0ffee00-0000-0000-0000-000000000001"}, "block", ""},
		{adapter.LerNETPhysical{Transport: "cellular", SIMSlot: 1, Subscription: "local:work"}, "work", "192.0.2.2"},
		{adapter.LerNETPhysical{Transport: "cellular", SIMSlot: 2, Subscription: "local:work"}, "work", "192.0.2.2"},
		{adapter.LerNETPhysical{Transport: "cellular", SIMSlot: 2, Subscription: "other:work"}, "travel", "192.0.2.3"},
		{adapter.LerNETPhysical{Transport: "cellular", SIMSlot: 1, Subscription: "other:work"}, "block", ""},
		{adapter.LerNETPhysical{}, "block", ""},
	} {
		source.current, source.reads = tc.network, 0
		result := router.PreMatch(adapter.InboundContext{Domain: "git.corp.example", Network: "tcp", Destination: destination}, nil)
		if tc.tag == "block" {
			if result.Action != adapter.PreMatchReject {
				t.Fatalf("%+v route=%v, expected rejection", tc.network, result)
			}
		} else if result.Outbound == nil || result.Outbound.Tag() != tc.tag {
			t.Fatalf("%+v route=%v, expected %s", tc.network, result, tc.tag)
		}
		if source.reads != 1 {
			t.Fatalf("route observed %d snapshots", source.reads)
		}
		query := new(mdns.Msg).SetQuestion("git.corp.example.", mdns.TypeA)
		reply, err := dnsRouter.Exchange(queryCtx, query, adapter.DNSQueryOptions{})
		if err != nil {
			t.Fatal(err)
		}
		if tc.tag == "block" {
			if reply.Rcode != mdns.RcodeRefused {
				t.Fatalf("%+v DNS unexpectedly resolved", tc.network)
			}
		} else if len(reply.Answer) != 1 || reply.Answer[0].(*mdns.A).A.String() != tc.answer {
			t.Fatalf("%+v DNS used wrong resolver: %v", tc.network, reply)
		}
		if source.reads != 2 {
			t.Fatalf("DNS did not take exactly one fresh observation: %d", source.reads)
		}
	}
	t.Run("established-stream", func(t *testing.T) {
		source.current = adapter.LerNETPhysical{Transport: "wifi", SSID: "CompanyOffice"}
		m := adapter.InboundContext{Domain: "git.corp.example", Destination: destination}
		office, peer := net.Pipe()
		defer office.Close()
		office.SetDeadline(time.Now().Add(2 * time.Second))
		router.RouteConnectionEx(ctx, peer, m, nil)
		echo := func(value byte) {
			t.Helper()
			if _, err := office.Write([]byte{value}); err != nil {
				t.Fatal(err)
			}
			var reply [1]byte
			if _, err := io.ReadFull(office, reply[:]); err != nil || reply[0] != value {
				t.Fatalf("open office flow: got %v, %v", reply, err)
			}
		}
		echo(1)
		source.current = adapter.LerNETPhysical{Transport: "wifi", SSID: "Guest"}
		fresh, peer := net.Pipe()
		defer fresh.Close()
		var rejection error
		router.RouteConnectionEx(ctx, peer, m, func(err error) { rejection = err })
		if rejection == nil {
			t.Fatal("new flow was not rejected by the guest-network policy")
		}
		echo(2)
	})
}
