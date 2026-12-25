// Package reminder accepts explicit one-shot requests from the current final transcript.
package reminder

import (
	"bud/mcp/number"
	"bud/tools"
	"fmt"
	"regexp"
	"strings"
	"unicode"
)

const Name = "reminder"
const digits = "[" + number.Digits + "]+"

var duration = regexp.MustCompile("^(" + digits + "|半)(个半小时|个小时|小时|分钟|秒钟|分|秒)")
var clock = regexp.MustCompile("^(今天|明天)?(早上|上午|中午|下午|晚上)?(" + digits + ")([点时:：])(半|" + digits + "分?)?")

func parseDuration(s string) (int, string) {
	sum, prev := 0, 86401
	for {
		m := duration.FindStringSubmatch(s)
		if m == nil {
			break
		}
		n, ok := number.Int(m[1])
		scale := 1
		if strings.HasSuffix(m[2], "小时") {
			scale = 3600
		} else if strings.HasPrefix(m[2], "分") {
			scale = 60
		}
		if m[1] == "半" && scale == 3600 {
			n, scale, ok = 1, 1800, true
		}
		if !ok || n > 86400/scale || scale >= prev {
			return 0, s
		}
		sum += n * scale
		prev = scale
		if m[2] == "个半小时" {
			sum += 1800
		}
		s = s[len(m[0]):]
	}
	return sum, s
}
func parseClock(s string) (string, string) {
	m := clock.FindStringSubmatch(s)
	if m == nil {
		return "", s
	}
	hour, ok := number.Int(m[3])
	if !ok || hour > 23 {
		return "", s
	}
	if m[2] != "" && hour > 12 {
		return "", s
	}
	if m[2] == "晚上" && hour == 12 {
		hour = 0
	} else if m[2] == "下午" || m[2] == "晚上" || m[2] == "中午" && hour < 10 {
		if hour < 12 {
			hour += 12
		}
	}
	if (m[2] == "上午" || m[2] == "早上") && hour == 12 {
		hour = 0
	}
	min := 0
	if m[5] == "半" {
		min = 30
	} else if m[5] != "" {
		min, ok = number.Int(strings.TrimSuffix(m[5], "分"))
		if !ok || min > 59 {
			return "", s
		}
	} else if m[4] == ":" || m[4] == "：" {
		return "", s
	}
	day := map[string]string{"今天": "today", "明天": "tomorrow", "": "next"}[m[1]]
	return fmt.Sprintf("%s/%02d:%02d", day, hour, min), s[len(m[0]):]
}
func Parse(text string) (tools.Action, string, bool) {
	s := strings.Trim(strings.ReplaceAll(text, " ", ""), " ，,。!！")
	for _, p := range []string{"请", "帮我", "给我", "设一个", "设置一个", "设置", "定个", "来个"} {
		s = strings.TrimPrefix(s, p)
	}
	none := tools.Action{}
	switch strings.Trim(s, "？?啊呢") {
	case "还有多久", "还剩多久", "倒计时还剩多久", "提醒还有多久", "倒计时还有多久", "还有哪些提醒", "有什么提醒", "有哪些提醒", "查看提醒", "查看倒计时", "我的提醒", "现在有几个提醒", "还有几分钟":
		return tools.Action{Op: "reminder_list"}, "", true
	case "取消提醒", "取消倒计时", "停止倒计时", "关闭倒计时", "删除提醒", "取消刚才的提醒", "取消计时":
		if strings.ContainsAny(s, "?？") {
			return none, "", false
		}
		return tools.Action{Op: "reminder_cancel"}, "", true
	}
	if !strings.Contains(s, "提醒") && !strings.Contains(s, "计时") && !strings.Contains(s, "叫我") && !strings.Contains(s, "叫醒我") {
		return none, "", false
	}
	if strings.Contains(s, "为什么") || strings.Contains(s, "是什么") || strings.Contains(s, "什么意思") || strings.HasPrefix(s, "怎么") || (strings.Contains(s, "叫我") && !strings.ContainsAny(s, "时点秒分")) {
		return none, "", false
	}
	bad := func() (tools.Action, string, bool) {
		return none, "还没设置。可以说，十分钟后提醒我喝水。", true
	}
	if strings.ContainsAny(s, "?？“”「」《》；;") || strings.Contains(s, "不要") || strings.Contains(s, "别提醒") || strings.Contains(s, "如果") || strings.Contains(s, "吗") || strings.Contains(s, "不提醒") || strings.Contains(s, "然后") || strings.Contains(s, "每天") {
		return bad()
	}
	if strings.HasPrefix(s, "取消") && strings.HasSuffix(s, "提醒") {
		name := strings.TrimSuffix(strings.TrimSuffix(strings.TrimPrefix(s, "取消"), "提醒"), "的")
		if name != "" {
			return tools.Action{Op: "reminder_cancel", Note: name}, "", true
		}
		return bad()
	}
	prefix := false
	for _, p := range []string{"倒计时", "计时", "提醒我", "叫我"} {
		if strings.HasPrefix(s, p) {
			s = strings.TrimPrefix(s, p)
			prefix = true
			break
		}
	}
	s = strings.TrimLeft(s, " 、，,:：")
	seconds, rest := parseDuration(s)
	at := ""
	if seconds == 0 {
		at, rest = parseClock(s)
		if at == "" {
			return bad()
		}
	}
	if seconds != 0 && (seconds < 10 || seconds > 86400) {
		return none, "倒计时可以设十秒到二十四小时。", true
	}
	rest = strings.TrimLeft(rest, " ，,")
	if !prefix {
		if rest == "倒计时" {
			rest = ""
		} else {
			if seconds > 0 && !strings.HasPrefix(rest, "后") && !strings.HasPrefix(rest, "以后") {
				return bad()
			}
			rest = strings.TrimLeft(strings.TrimPrefix(strings.TrimPrefix(rest, "以"), "后"), " ，,")
			matched := false
			for _, p := range []string{"提醒我", "叫我", "提醒", "叫醒我"} {
				if strings.HasPrefix(rest, p) {
					rest = strings.TrimPrefix(rest, p)
					matched = true
					break
				}
			}
			if !matched {
				return bad()
			}
		}
	} else {
		rest = strings.TrimPrefix(rest, "后")
	}
	rest = strings.Trim(rest, " ，,。:：")
	if strings.IndexFunc(rest, unicode.IsControl) >= 0 || strings.ContainsAny(rest, "/\\") || strings.Contains(rest, "提醒") || strings.Contains(rest, "倒计时") || strings.Contains(rest, "分钟后") || strings.Contains(rest, "小时后") {
		return bad()
	}
	return tools.Action{Op: "reminder_set", Seconds: seconds, At: at, Note: rest}, "", true
}
