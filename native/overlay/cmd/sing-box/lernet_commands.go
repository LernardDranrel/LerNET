//go:build !lernet_generic

package main

// The guardian trusts this executable by hash. Keep the command boundary at
// compile time; an argument, environment variable or renamed file cannot switch it.
func configureLerNETCommands() {
	for _, command := range mainCommand.Commands() {
		if command.Name() != "expert" {
			mainCommand.RemoveCommand(command)
		}
	}
}
