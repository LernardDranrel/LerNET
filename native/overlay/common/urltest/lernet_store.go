package urltest

import (
	"context"

	"github.com/sagernet/sing-box/adapter"
	N "github.com/sagernet/sing/common/network"
	"github.com/sagernet/sing/service"
)

// URLTestForInstance keeps cancellation tied to this control request. The
// native instance owns the certificate store, including Android's platform
// roots. Never copy the instance's other services or modify the caller's registry.
func URLTestForInstance(request, instance context.Context, link string, detour N.Dialer) (uint16, error) {
	if store := service.FromContext[adapter.CertificateStore](instance); store != nil {
		request = service.ContextWith[adapter.CertificateStore](service.ExtendContext(request), store)
	}
	delay, err := URLTest(request, link, detour)
	// The control API reserves 0 for an unavailable result. A completed
	// sub-millisecond HEAD, like any Android Boost reply, is still a reply.
	if err == nil && delay == 0 {
		delay = 1
	}
	return delay, err
}
