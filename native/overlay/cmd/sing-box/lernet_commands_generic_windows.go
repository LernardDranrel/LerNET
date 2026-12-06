//go:build lernet_generic

package main

import (
	"encoding/json"
	"github.com/sagernet/sing-box/lernet/physical"
	"github.com/spf13/cobra"
)

func configureLerNETCommands() {
	mainCommand.AddCommand(&cobra.Command{
		Use: "lernet-network-info", Args: cobra.NoArgs, Short: "Read physical network identities for the LerNET rule editor",
		RunE: func(cmd *cobra.Command, args []string) error {
			return json.NewEncoder(cmd.OutOrStdout()).Encode(physical.WindowsInventory())
		},
	})
}
