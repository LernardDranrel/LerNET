package rule

import (
	"context"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/lernet/physical"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing/service"
)

type lerNETNetworkItem struct {
	condition option.LerNETNetworkCondition
	read      func(adapter.NetworkManager) adapter.LerNETPhysical
	network   adapter.NetworkManager
}

func newLerNETNetworkItem(ctx context.Context, network adapter.NetworkManager, condition option.LerNETNetworkCondition) (*lerNETNetworkItem, error) {
	if err := condition.Validate(); err != nil {
		return nil, err
	}
	read := physical.Current
	if source := service.FromContext[physical.Source](ctx); source != nil {
		read = source.Current
	}
	return &lerNETNetworkItem{condition, read, network}, nil
}

func (item *lerNETNetworkItem) Match(metadata *adapter.InboundContext) bool {
	if metadata.LerNETPhysical == nil {
		current := item.read(item.network)
		metadata.LerNETPhysical = &current
	}
	return physical.Matches(item.condition, *metadata.LerNETPhysical)
}

func (item *lerNETNetworkItem) String() string { return "lernet_network=" + item.condition.Transport }
