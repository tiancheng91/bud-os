package reminder

import (
	"bud/mcp/internal/bridge"
	"bud/tools"
	"charm.land/fantasy"
	"context"
	_ "embed"
)

// The model decides whether this exact request is safe. It cannot rewrite the
// reminder, supply new text from memory, or silently change its time.
//
//go:embed prompt.txt
var prompt string

func New(a tools.Action, selectAction bridge.Execute) fantasy.AgentTool {
	return fantasy.NewAgentTool(Name, prompt,
		func(ctx context.Context, _ struct{}, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
			if a.Op != "reminder_set" {
				return fantasy.NewTextErrorResponse("拒绝"), nil
			}
			return bridge.Run(ctx, call, struct{}{}, a, selectAction)
		})
}
