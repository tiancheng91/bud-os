package storybook

import (
	"bud/mcp/internal/bridge"
	"bud/tools"
	"charm.land/fantasy"
	"context"
	_ "embed"
	"regexp"
	"strings"
)

const Name = "storybook"

var request = regexp.MustCompile("(云故事|故事书|编.{0,6}故事|讲.{0,10}(月亮|森林|大海).{0,4}故事|听.{0,10}(月亮|森林|大海).{0,4}故事)")

func Match(q string) bool {
	return !strings.Contains(q, "本地") && request.MatchString(q)
}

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
