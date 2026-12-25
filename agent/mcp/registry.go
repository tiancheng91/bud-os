// Package mcp registers in-process Fantasy tools. No transport, daemon or
// remote registration is needed. A read-only turn cannot see actuators.
package mcp

import (
	"bud/mcp/internal/bridge"
	"bud/mcp/play_match"
	"bud/mcp/player"
	"bud/mcp/search_library"
	"charm.land/fantasy"
)

func Registry(exec bridge.Execute, allowPlayback bool) []fantasy.AgentTool {
	registered := []fantasy.AgentTool{search_library.New(exec)}
	if allowPlayback {
		registered = append(registered, player.New(exec), play_match.New(exec))
	}
	return registered
}
