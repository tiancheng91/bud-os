package storybook

import (
	"bud/mcp/internal/bridge"
	"bud/tools"
	"charm.land/fantasy"
	"context"
	_ "embed"
)

const Name = "storybook"

type input struct {
	Topic string `json:"topic"`
}

//go:embed prompt.txt
var prompt string

func New(selectAction bridge.Execute) fantasy.AgentTool {
	return fantasy.NewAgentTool(Name, prompt, func(ctx context.Context, in input, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
		return bridge.Run(ctx, call, in, tools.Action{Op: "cloud_story", Note: in.Topic}, selectAction)
	})
}
