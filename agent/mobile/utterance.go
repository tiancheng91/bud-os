package mobile

import (
	"strings"
	"unicode"
	"unicode/utf8"
)

// Examine a normalized copy only. Never alter the utterance sent to intent
// rules: in particular a negative command must not become a positive one.
func validUtterance(text string, fromWake bool) bool {
	key := strings.Map(func(r rune) rune {
		if unicode.IsLetter(r) || unicode.IsDigit(r) {
			return unicode.ToLower(r)
		}
		return -1
	}, text)
	if fromWake {
		for _, name := range []string{"你好芽芽", "你好丫丫", "你好牙牙", "你好鸭鸭", "芽芽你好", "芽芽", "丫丫", "牙牙", "鸭鸭"} {
			if tail, ok := strings.CutPrefix(key, name); ok {
				key = tail
				break
			}
		}
		// A clipped syllable is common just after the speaker stops. Keep
		// one-word controls and refusals. Follow-ups may be a single new word.
		if utf8.RuneCountInString(key) < 2 {
			switch key {
			case "停", "换", "播", "关", "不":
				return true
			default:
				return false
			}
		}
		switch key {
		case "我在", "我在呀", "我在啊", "在呀", "在啊", "来了", "来啦", "在丫", "我在听", "我在听你想听什么":
			return false
		}
	}
	switch key {
	case "", "无语音", "无有效语音", "未检测到语音", "背景噪音", "背景噪声", "听不清楚的声音", "silence", "nospeech", "inaudible":
		return false
	}
	if strings.Trim(key, "嗯啊呃额唔哦噢诶哎呀哈哼") == "" {
		return false
	}
	switch strings.TrimSpace(text) {
	case "[音乐]", "【音乐】", "[噪音]", "[噪声]", "[静音]", "[music]", "[noise]", "<|nospeech|>":
		return false
	}
	return true
}
