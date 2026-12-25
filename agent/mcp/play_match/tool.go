// Package play_match requests playback using non-empty local selectors.
package play_match

import (
	"bud/mcp/internal/bridge"
	"charm.land/fantasy"
	"context"
	_ "embed"
)

const Name = "play_match"

//go:embed prompt.txt
var prompt string

func New(exec bridge.Execute) fantasy.AgentTool {
	return fantasy.NewAgentTool(Name, prompt, func(ctx context.Context, q bridge.Filter, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
		return bridge.Run(ctx, call, q, q.Action(Name), exec)
	})
}
