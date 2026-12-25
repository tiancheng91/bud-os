// Package mcp registers in-process Fantasy tools. No transport, daemon or
// remote registration is needed. A read-only turn cannot see actuators.
package mcp

import (
	"bud/mcp/internal/bridge"
	"bud/mcp/pause_media"
	"bud/mcp/play_match"
	"bud/mcp/player"
	"bud/mcp/search_library"
	"bud/mcp/volume"
	"bud/tools"
	"charm.land/fantasy"
)

func Registry(exec bridge.Execute, allowPlayback bool) []fantasy.AgentTool {
	registered := []fantasy.AgentTool{search_library.New(exec)}
	if allowPlayback {
		registered = append(registered, player.New(exec), play_match.New(exec))
	}
	return registered
}

// ForPrompt confines explicit volume operations to the selected target and level.
// Ordinary dialogue keeps a stable, read-only tool prefix.
func ForPrompt(exec bridge.Execute, prompt string, diagnostic bool) []fantasy.AgentTool {
	a, blocked := tools.Rule(prompt)
	if !blocked && a.Op == volume.Name && a.Valid() {
		return []fantasy.AgentTool{volume.New(exec, a)}
	}
	return Registry(exec, diagnostic || tools.PlaybackRequest(prompt))
}

// ForTurn scopes the AI pause tool to current or temporarily ducked playback.
func ForTurn(exec bridge.Execute, prompt string, diagnostic, canPause bool) []fantasy.AgentTool {
	registered := ForPrompt(exec, prompt, diagnostic)
	if canPause && tools.MayOfferPause(prompt) && len(registered) == 1 && registered[0].Info().Name == search_library.Name {
		registered = append(registered, pause_media.New(exec))
	}
	return registered
}
