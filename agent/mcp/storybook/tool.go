package storybook

import (
	"bud/mcp/internal/bridge"
	"bud/tools"
	"charm.land/fantasy"
	"context"
	_ "embed"
	"regexp"
)

const Name = "storybook"

var request = regexp.MustCompile(`(讲|编|创作|写|说|想听|听个|听一个|来个|来一个).{0,80}故事|故事.{0,40}(讲给我听|给我讲|编一个)|云故事`)
var local = regexp.MustCompile(`本地|曲库|播放|放个|放一个|放首|放故事|放点|听专辑`)

func Match(q string) bool {
	return !local.MatchString(q) && request.MatchString(q)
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
