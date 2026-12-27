// Package search_library provides read-only local catalog discovery.
package search_library

import (
	"bud/mcp/internal/bridge"
	"charm.land/fantasy"
	"context"
)

const Name = "search_library"

func New(exec bridge.Execute) fantasy.AgentTool {
	return fantasy.NewAgentTool(Name, "只查本地曲库。只读。仅用于曲库问题。筛选条件可选 title 曲名、album 专辑、artist 歌手、genre 风格。favorite 仅收藏。category 分类仅 kids/music/story。", func(ctx context.Context, q bridge.Filter, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
		return bridge.Run(ctx, call, q, q.Action(Name), exec)
	})
}
