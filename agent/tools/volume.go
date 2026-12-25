package tools

import (
	"strconv"
	"strings"
)

// A small, closed grammar keeps common controls local, fast and independent of
// the LLM. Only whole commands count. Song names and negative phrases never do.
func volumeRule(s string) (Action, bool) {
	s = strings.ToLower(strings.ReplaceAll(s, " ", ""))
	s = strings.TrimPrefix(s, "把")
	a := Action{Op: "volume", Target: "media"}
	targeted := false
	for _, p := range []string{"芽芽说话", "芽芽", "你说话", "你", "ai语音", "ai朗读", "ai", "语音", "朗读", "说话", "播报", "系统媒体", "系统", "媒体", "音乐"} {
		if rest, ok := strings.CutPrefix(s, p); ok {
			targeted = true
			switch p {
			case "系统媒体", "系统", "媒体", "音乐":
			default:
				a.Target = "voice"
			}
			s = strings.TrimPrefix(rest, "的")
			break
		}
	}
	s, named := strings.CutPrefix(s, "音量")
	if !named {
		s, named = strings.CutPrefix(s, "声音")
	}
	if !named && !targeted {
		switch s {
		case "静音", "取消静音", "解除静音", "恢复声音", "恢复音量", "打开声音", "关掉声音", "关闭声音", "小点声", "大点声", "小声点", "大声点":
		default:
			return Action{}, false
		}
	}
	switch s {
	case "大一点", "大点", "大声一点", "大声点", "调大", "调大一点", "调大点", "提高", "提高一点", "增大", "调高", "调高一点", "加大", "放大一点", "加一点", "开大一点", "大点声":
		a.Change = "up"
	case "小一点", "小点", "小声一点", "小声点", "调小", "调小一点", "调小点", "降低", "降低一点", "减小", "调低", "调低一点", "小点声", "轻一点", "减一点", "开小一点":
		a.Change = "down"
	case "静音", "关掉声音", "关闭声音":
		a.Change = "mute"
	case "取消静音", "解除静音", "恢复声音", "恢复音量", "打开声音":
		a.Change = "unmute"
	default:
		if !named {
			return Action{}, false
		}
		for _, w := range []string{"调整到", "设置为", "调到", "调成", "设为", "设成", "设到", "改为", "设置成"} {
			if n, ok := strings.CutPrefix(s, w); ok {
				s = n
				break
			}
		}
		n, ok := percentage(s)
		if !ok {
			return Action{}, false
		}
		a.Change = "set"
		a.Percent = &n
	}
	return a, true
}

func percentage(s string) (int, bool) {
	if s == "一半" {
		return 50, true
	}
	if n, ok := strings.CutPrefix(s, "百分之"); ok {
		s = n
	} else if n, ok := strings.CutSuffix(s, "%"); ok {
		s = n
	} else if n, ok := strings.CutSuffix(s, "％"); ok {
		s = n
	} else {
		return 0, false
	}
	if s == "一百" {
		return 100, true
	}
	if n, err := strconv.Atoi(s); err == nil {
		return n, n >= 0 && n <= 100 && strconv.Itoa(n) == s
	}
	digits := map[rune]int{'零': 0, '一': 1, '二': 2, '三': 3, '四': 4, '五': 5, '六': 6, '七': 7, '八': 8, '九': 9}
	rs := []rune(s)

	if len(rs) == 0 || len(rs) > 3 {
		return 0, false
	}
	for _, r := range rs {
		if _, ok := digits[r]; r != '十' && !ok {
			return 0, false
		}
	}
	if len(rs) == 1 && rs[0] != '十' {
		return digits[rs[0]], true
	}
	tens := 1
	if rs[0] != '十' {
		tens = digits[rs[0]]
		rs = rs[1:]
		if tens < 2 || rs[0] != '十' {
			return 0, false
		}
	}
	if len(rs) == 1 {
		return tens * 10, true
	}
	if len(rs) != 2 || rs[1] == '十' || rs[1] == '零' {
		return 0, false
	}
	return tens*10 + digits[rs[1]], true
}
