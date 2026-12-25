// Package volume exposes only the exact adjustment authorized by this utterance.
package volume

import (
	"bud/mcp/internal/bridge"
	"bud/tools"
	"charm.land/fantasy"
	"context"
)

const Name = "volume"

type input struct {
	Target  string `json:"target"`
	Change  string `json:"change"`
	Percent *int   `json:"percent,omitempty"`
}

func New(exec bridge.Execute, allowed tools.Action) fantasy.AgentTool {
	return fantasy.NewAgentTool(Name, "仅按当前明确指令调节 media 系统媒体或 voice 芽芽朗读音量。change 为 up、down、mute、unmute 或 set。仅 set 需要 0 到 100 的整数 percent。", func(ctx context.Context, q input, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
		a := tools.Action{Op: Name, Target: q.Target, Change: q.Change, Percent: q.Percent}
		if allowed.Op != Name || !allowed.Valid() || a.Target != allowed.Target || a.Change != allowed.Change || (allowed.Percent != nil && (a.Percent == nil || *a.Percent != *allowed.Percent)) {
			return fantasy.NewTextErrorResponse("拒绝"), nil
		}
		return bridge.Run(ctx, call, q, a, exec)
	})
}
