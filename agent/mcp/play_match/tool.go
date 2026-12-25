// Package play_match requests playback using non-empty local selectors.
package play_match

import (
	"bud/mcp/internal/bridge"
	"charm.land/fantasy"
	"context"
)

const Name = "play_match"

func New(exec bridge.Execute) fantasy.AgentTool {
	return fantasy.NewAgentTool(Name, "仅明确点播请求，按 title、album、artist、genre、category 筛选后在设备播放，空条件禁止。曲名不唯一时请用户选择。", func(ctx context.Context, q bridge.Filter, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
		return bridge.Run(ctx, call, q, q.Action(Name), exec)
	})
}
