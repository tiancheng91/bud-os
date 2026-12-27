// Package pause_media exposes only a reversible pause for a live playback session.
package pause_media

import (
	"bud/mcp/internal/bridge"
	"bud/tools"
	"charm.land/fantasy"
	"context"
)

const Name = "pause_media"

func New(exec bridge.Execute) fantasy.AgentTool {
	return fantasy.NewAgentTool(Name, "只响应本轮明确暂停当前媒体的请求。退出、取消、关闭、停止音乐、儿歌、歌曲、故事或播放，均暂停并保留进度。退出聊天、关闭应用、取消暂停不调用。否定、引用、咨询或意图不明不调用。不凭历史执行。直接调用。保持安静。", func(ctx context.Context, _ struct{}, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
		return bridge.Run(ctx, call, struct{}{}, tools.Action{Op: "pause"}, exec)
	})
}
