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
	return fantasy.NewAgentTool(Name, "仅当本轮明确要求暂停当前播放的媒体时调用。退出、取消、关闭、停止音乐、儿歌、歌曲、故事或播放等均表示暂停，保留进度。不要用于退出聊天、关闭应用、取消暂停、否定、引用、咨询或意图不明的情况。不要根据历史内容执行。直接调用，不要说话。", func(ctx context.Context, _ struct{}, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
		return bridge.Run(ctx, call, struct{}{}, tools.Action{Op: "pause"}, exec)
	})
}
