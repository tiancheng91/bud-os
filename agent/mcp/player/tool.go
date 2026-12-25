// Package player exposes only a narrow playback control allowlist.
package player

import (
	"bud/mcp/internal/bridge"
	"bud/tools"
	"charm.land/fantasy"
	"context"
)

const Name = "player"

type input struct {
	Op       string `json:"op"`
	Category string `json:"category,omitempty"`
}

func New(exec bridge.Execute) fantasy.AgentTool {
	return fantasy.NewAgentTool(Name, "仅明确指令。op 可用 next, prev, pause, resume, recommend, play_category。category 仅 kids/music/story。", func(ctx context.Context, q input, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
		switch q.Op {
		case "next", "prev", "pause", "resume", "recommend", "play_category":
			return bridge.Run(ctx, call, q, tools.Action{Op: q.Op, Category: q.Category}, exec)
		}
		return fantasy.NewTextErrorResponse("拒绝"), nil
	})
}
