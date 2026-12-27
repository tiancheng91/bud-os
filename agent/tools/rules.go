// Package tools is the actuator boundary. No shell, URL, or filesystem tools.
package tools

import (
	"regexp"
	"strings"
	"unicode"
	"unicode/utf8"
)

// MaxReceiptBytes bounds every host-to-agent tool result, including UTF-8 text.
const MaxReceiptBytes = 512

var alarmTime = regexp.MustCompile("^(today|tomorrow|next)/([01][0-9]|2[0-3]):[0-5][0-9]$")

// Action contains only logical selectors. Paths, content URIs and SQL are never
// part of a model tool or a command receipt.
type Action struct {
	Seconds int    `json:"seconds,omitempty"`
	At      string `json:"at,omitempty"`
	Note    string `json:"note,omitempty"`
	Target  string `json:"target,omitempty"`
	Change  string `json:"change,omitempty"`
	Percent *int   `json:"percent,omitempty"`

	Language    string `json:"language,omitempty"`
	ContentType string `json:"content_type,omitempty"`
	Vocal       string `json:"vocal,omitempty"`
	Tempo       string `json:"tempo,omitempty"`
	Scene       string `json:"scene,omitempty"`

	Favorite bool   `json:"favorite,omitempty"`
	Op       string `json:"op"`
	Category string `json:"category,omitempty"`
	Title    string `json:"title,omitempty"`
	Album    string `json:"album,omitempty"`
	Artist   string `json:"artist,omitempty"`
	Genre    string `json:"genre,omitempty"`
}

// Story topics are short creative briefs, never paths, contact details or system text.
var privateTopic = regexp.MustCompile(`[0-9０-９]{5}|https?[:：]|www[.]|手机号|身份证|家庭住址|密码|密钥`)

func ValidStoryTopic(s string) bool {
	if s == "" || !utf8.ValidString(s) || strings.TrimSpace(s) != s || utf8.RuneCountInString(s) > 64 || privateTopic.MatchString(strings.ToLower(s)) {
		return false
	}
	for _, r := range s {
		if !unicode.IsLetter(r) && !unicode.IsNumber(r) && !strings.ContainsRune(" ，。！？、：；,.!?‘’“”《》-—", r) {
			return false
		}
	}
	return strings.IndexFunc(s, unicode.IsLetter) >= 0
}

func (a Action) Valid() bool {
	switch a.Category {
	case "", "kids", "music", "story":
	default:
		return false
	}
	filtered := a.Favorite
	for _, v := range []string{a.Title, a.Album, a.Artist, a.Genre, a.Language, a.ContentType, a.Vocal, a.Tempo, a.Scene} {
		if v == "" {
			continue
		}
		if !utf8.ValidString(v) || len(v) > 192 || strings.TrimSpace(v) != v || strings.IndexFunc(v, unicode.IsControl) >= 0 || strings.ContainsAny(v, "/\\") {
			return false
		}
		filtered = true
	}
	if a.Op == "reminder_set" || a.Op == "reminder_cancel" || a.Op == "reminder_list" || a.Op == "time_now" || a.Op == "date_now" || a.Op == "cloud_story" {
		if filtered || a.Category != "" || a.Target != "" || a.Change != "" || a.Percent != nil || !utf8.ValidString(a.Note) || strings.IndexFunc(a.Note, unicode.IsControl) >= 0 {
			return false
		}
		if a.Op == "reminder_set" {
			return a.Seconds >= 10 && a.Seconds <= 86400 && a.At == "" || a.Seconds == 0 && alarmTime.MatchString(a.At)
		}
		if a.Op == "cloud_story" {
			return a.Seconds == 0 && a.At == "" && ValidStoryTopic(a.Note)
		}
		return a.Seconds == 0 && a.At == "" && (a.Note == "" || a.Op == "reminder_cancel")
	}
	if a.Seconds != 0 || a.Note != "" || a.At != "" {
		return false
	}
	if a.Op == "volume" {
		if filtered || a.Category != "" || (a.Target != "media" && a.Target != "voice") {
			return false
		}
		switch a.Change {
		case "up", "down", "mute", "unmute":
			return a.Percent == nil
		case "set":
			return a.Percent != nil && *a.Percent >= 0 && *a.Percent <= 100
		}
		return false
	}
	if a.Target != "" || a.Change != "" || a.Percent != nil {
		return false
	}
	switch a.Op {
	case "search_library":
		return true // Empty filters request a bounded summary.
	case "play_match":
		return filtered || a.Category != ""
	case "play_category":
		return a.Category != "" && !filtered
	case "learn", "recommend", "next", "prev", "pause", "resume", "repeat", "quieter", "louder", "sleep":
		return a.Category == "" && !filtered
	}
	return false
}

func Clean(s string) string {
	return strings.TrimSpace(strings.TrimLeft(strings.TrimPrefix(strings.TrimSpace(s), "你好芽芽"), " ，,。！？!？"))
}

func containsAny(s string, words ...string) bool {
	for _, w := range words {
		if strings.Contains(s, w) {
			return true
		}
	}
	return false
}

func normalize(s string) string {
	s = strings.Trim(Clean(s), " 。！!,，")
	for _, prefix := range []string{"请", "帮我", "给我"} {
		s = strings.TrimSpace(strings.TrimPrefix(s, prefix))
	}
	return s
}

func queryPrefix(s string) (rest string, ok bool) {
	if strings.HasPrefix(s, "放学") || strings.HasPrefix(s, "放假") || strings.HasPrefix(s, "放风筝") || strings.HasPrefix(s, "放下") {
		return "", false
	}
	for _, prefix := range []string{"播放", "我想听", "想听", "放一首", "放一张", "放一些", "放点", "放个", "放"} {
		if v, found := strings.CutPrefix(s, prefix); found {
			return strings.TrimSpace(v), true
		}
	}
	return "", false
}

// A question about music does not authorize a model to operate the player.
func PlaybackRequest(s string) bool {
	s = normalize(s)
	a, blocked := Rule(s)
	return !blocked && a.Valid() && a.Op != "search_library" && a.Op != "volume" && a.Op != "learn"
}

func isQuestion(s string) bool {
	return containsAny(s, "吗", "？", "?", "为什么", "怎么", "是什么", "如何", "什么意思", "能否", "有什么", "是谁", "哪里", "怎样", "哪个")
}

// DirectPause is separate from general media matches. Only the engine
// with a current playback grant may use this exact, single-action path.
func DirectPause(text string) bool {
	switch normalize(text) {
	case "暂停", "暂停播放", "停止播放", "暂停音乐", "暂停儿歌", "暂停故事":
		return true
	}
	return false
}

// MayOfferPause only vetoes unsafe contexts. The model decides ambiguous intent.
func MayOfferPause(text string) bool {
	s := normalize(text)
	return s != "" && !isQuestion(s) && !containsAny(s, "不", "别", "没让", "取消暂停", "退出聊天", "退出对话", "结束对话", "关闭应用", "退出应用", "退出软件", "关机", "麦克风", "取消静音", "说", "然后", "或者", "同时", "还是", "“", "”", "「", "」", "‘", "’", "《", "》", "\"", "'")
}

func Rule(s string) (a Action, blocked bool) {
	s = normalize(s)
	if s == "" {
		return a, true
	}
	switch s {
	case "陪我学", "陪我学一会", "陪我学一会儿", "陪宝宝玩一会", "陪宝宝玩一会儿", "陪我玩一会儿", "开始启蒙", "开始启蒙学习", "开始陪伴模式":
		return Action{Op: "learn"}, false
	case "下一首", "下一个", "换一首":
		return Action{Op: "next"}, false
	case "上一首", "上一个":
		return Action{Op: "prev"}, false
	case "播放", "继续", "继续播放":
		return Action{Op: "resume"}, false
	case "再听一遍", "重播":
		return Action{Op: "repeat"}, false
	case "声音小一点", "小声一点":
		return Action{Op: "quieter"}, false
	case "声音大一点", "大声一点":
		return Action{Op: "louder"}, false
	case "晚安", "休眠":
		return Action{Op: "sleep"}, false
	case "播放我的收藏", "播放我喜欢的歌", "放我喜欢的歌", "播放收藏", "播放收藏的音乐", "我想听收藏的歌":
		return Action{Op: "play_match", Favorite: true}, false
	case "查看我的收藏", "我喜欢的歌有哪些":
		return Action{Op: "search_library", Favorite: true}, false
	case "猜你喜欢", "播放猜你喜欢", "推荐一些儿歌", "推荐儿歌":
		return Action{Op: "recommend"}, false
	case "讲故事":
		return Action{Op: "play_category", Category: "story"}, false
	case "换成音乐":
		return Action{Op: "play_category", Category: "music"}, false
	}
	if v, ok := volumeRule(s); ok {
		return v, false
	}
	q := strings.TrimRight(s, "？?")
	if q == "曲库里有什么" || q == "有哪些歌" || q == "有哪些专辑" || q == "查看曲库" {
		return Action{Op: "search_library"}, false
	}
	if strings.HasPrefix(q, "有哪些") {
		terms := strings.TrimPrefix(q, "有哪些")
		if hit, ok := listening(terms); ok {
			hit.Op = "search_library"
			return hit, false
		}
		if cat := category(terms); cat != "" {
			return Action{Op: "search_library", Category: cat}, false
		}
	}
	if strings.HasSuffix(q, "有哪些歌") {
		a = Action{Op: "search_library", Artist: strings.TrimSpace(strings.TrimSuffix(q, "有哪些歌"))}
		if a.Valid() {
			return a, false
		}
		return Action{}, true
	}
	if isQuestion(s) {
		return Action{}, false
	}
	// Only apply negative / quoted / conflicting intent guards to control
	// phrases. A question like "为什么月亮和太阳不一样" must reach the LLM.
	rest, request := queryPrefix(s)
	if !request && !containsAny(s, "不放", "别放", "不要放", "播放", "放点", "放一首", "放儿歌", "放音乐", "放故事", "想听", "下一首", "上一首", "下一个", "上一个", "暂停", "继续", "晚安", "音量", "再听", "换歌", "重播", "休眠", "小声", "大声", "声音小一点", "声音大一点") {
		return a, false
	}
	if (request && strings.Contains(s, "取消")) || containsAny(s, "不要", "不用", "不能", "不想", "不许", "不放", "别放", "别播", "别换", "别切", "不换", "不播", "没让", "否定", "先", "再放", "然后", "还是", "或者", "、", "“", "”", "「", "」", "‘", "’", "\"", "'", "，", ",", "；", ";", "说") || strings.HasPrefix(s, "不") || strings.HasPrefix(s, "别") {
		return a, true
	}
	if !request {
		if containsAny(s, "和", "再", "又", "同时", "但", "并", "也") && containsAny(s, "暂停", "继续", "下一首", "上一首", "换歌", "晚安") {
			return a, true
		}
		return a, false
	}
	if containsAny(rest, "不许", "不要", "别", "禁止", "同时", "播放", "下一首", "上一首", "暂停", "继续", "晚安", "休眠", "再听", "换歌", "停止", "音量", "再播", "并且", "以及") {
		return a, true
	}
	if cat := category(rest); cat != "" {
		return Action{Op: "play_category", Category: cat}, false
	}
	if a, ok := listening(rest); ok {
		return a, false
	}
	return match(rest)
}

func category(s string) string {
	switch s {
	case "儿歌":
		return "kids"
	case "音乐":
		return "music"
	case "故事":
		return "story"
	}
	return ""
}

func match(rest string) (Action, bool) {
	a := Action{Op: "play_match"}
	if strings.Contains(rest, "和") && !strings.Contains(rest, "《") {
		return Action{}, true
	}
	// Treat Chinese book-title marks as a name only when the complete
	// argument is one title, not a quoted command or an extra action.
	field := &a.Title
	switch {
	case strings.HasPrefix(rest, "分组"):
		field = &a.Album
		rest = strings.TrimPrefix(rest, "分组")
	case strings.HasPrefix(rest, "专辑"):
		field = &a.Album
		rest = strings.TrimPrefix(rest, "专辑")
	case strings.HasPrefix(rest, "歌手"):
		field = &a.Artist
		rest = strings.TrimSuffix(strings.TrimPrefix(rest, "歌手"), "的歌")
	case strings.HasSuffix(rest, "的歌"):
		field = &a.Artist
		rest = strings.TrimSuffix(rest, "的歌")
	case strings.HasPrefix(rest, "风格"):
		field = &a.Genre
		rest = strings.TrimPrefix(rest, "风格")
	case strings.HasSuffix(rest, "风格的音乐"):
		field = &a.Genre
		rest = strings.TrimSuffix(rest, "风格的音乐")
	case strings.HasPrefix(rest, "歌曲"):
		rest = strings.TrimPrefix(rest, "歌曲")
	case rest == "轻音乐" || rest == "古典" || rest == "爵士" || rest == "摇滚" || rest == "民谣" || rest == "流行" || rest == "摇篮曲" || rest == "纯音乐":
		field = &a.Genre
	}
	rest = strings.TrimSpace(rest)
	if strings.HasPrefix(rest, "《") && strings.HasSuffix(rest, "》") {
		rest = strings.TrimSpace(strings.TrimSuffix(strings.TrimPrefix(rest, "《"), "》"))
	}
	if strings.ContainsAny(rest, "《》") {
		return Action{}, true
	}
	*field = rest
	if !a.Valid() {
		return Action{}, true
	}
	return a, false
}

// Parse an explicit combination of attributes. Unknown words stay part of
// the song name instead of silently widening a constrained request.
func listening(rest string) (Action, bool) {
	a := Action{Op: "play_match"}
	pick := func(slot *string, words ...string) {
		for _, w := range words {
			if strings.Contains(rest, w) {
				*slot = w
				rest = strings.Replace(rest, w, "", 1)
				return
			}
		}
	}
	for _, keyword := range []string{"我喜欢的", "收藏的"} {
		if strings.HasPrefix(rest, keyword) {
			a.Favorite = true
			rest = strings.TrimPrefix(rest, keyword)
			break
		}
	}
	pick(&a.Language, "双语", "中文", "英文", "英语")
	if a.Language == "英语" {
		a.Language = "英文"
	}
	pick(&a.Tempo, "舒缓", "欢快", "适中")
	pick(&a.Scene, "磨耳朵", "睡前", "安抚", "游戏")
	pick(&a.Genre, "摇篮曲", "轻音乐", "钢琴", "古典", "爵士", "自然白噪音")
	pick(&a.Vocal, "纯音乐", "人声")
	rest = strings.TrimLeft(rest, "的 ")
	if rest == "儿歌" {
		a.Category = "kids"
		rest = ""
	}
	if rest == "童谣" || rest == "的童谣" {
		a.ContentType = "童谣"
		rest = ""
	}
	if a.Scene == "磨耳朵" && a.Category == "" {
		a.Category = "kids"
	}
	if strings.Trim(rest, "的 ") != "" || !a.Valid() {
		return Action{}, false
	}
	return a, true
}
