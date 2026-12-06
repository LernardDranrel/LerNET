//go:build !windows

package physical

import "github.com/sagernet/sing-box/adapter"

func Current(network adapter.NetworkManager) adapter.LerNETPhysical {
	if network != nil && network.InterfaceMonitor() != nil {
		if active := network.InterfaceMonitor().DefaultInterface(); active != nil {
			return readPublished(active.Index)
		}
	}
	return adapter.LerNETPhysical{}
}
