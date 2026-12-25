// Package search_library provides read-only local catalog discovery.
package search_library

import (
	"bud/mcp/internal/bridge"
	"charm.land/fantasy"
	"context"
)

const Name = "search_library"

func New(exec bridge.Execute) fantasy.AgentTool {
	return fantasy.NewAgentTool(Name, "只读检索本地曲库，按 title 曲名、album 专辑、artist 歌手、genre 风格、favorite 仅收藏、category 分类 kids/music/story 筛选。仅曲库问题使用。", func(ctx context.Context, q bridge.Filter, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
		return bridge.Run(ctx, call, q, q.Action(Name), exec)
	})
}
