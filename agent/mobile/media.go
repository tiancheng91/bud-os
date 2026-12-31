package mobile

import (
	"bud/tools"
	"strings"
)

// Only unambiguous, frequent commands bypass the model.
func shortcut(text string) string {
	switch strings.Trim(text, " 。！!，,.") {
	case "关闭音乐", "停止播放":
		return "stop_all"
	case "暂停":
		return "pause_now"
	}
	return ""
}

// Honor an explicit category when the model confuses songs and nursery rhymes.
func mediaFilter(text string, a tools.Action) tools.Action {
	if strings.Contains(text, "儿歌") && !strings.Contains(text, "音乐") && !strings.Contains(text, "故事") {
		a.Category = "kids"
	}
	return a
}
