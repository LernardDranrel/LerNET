//go:build !windows

package dialer

import (
	"net"

	"github.com/sagernet/sing-box/adapter"
)

func LerNETDirectFamilySnapshot(manager adapter.NetworkManager) LerNETDirectFamilies {
	result := unknownDirectFamilies("platform_underlay_addresses")
	if manager == nil {
		return result
	}
	current := manager.DefaultNetworkInterface()
	if current == nil || current.Flags&net.FlagUp == 0 || len(current.Addresses) == 0 {
		return result
	}
	result.Interface = current.Name
	result.recordAddresses(current.Addresses)
	return result
}
