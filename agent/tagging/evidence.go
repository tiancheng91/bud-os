package tagging

import (
	"slices"
	"strings"
)

// Only unambiguous labels in the display fields can validate these tags.
// They describe catalog labels, not measurements or recommendations.
var choices = map[string][]string{
	"language":     {"中文", "英文", "双语", "其他"},
	"content_type": {"儿歌", "童谣", "故事", "音乐", "自然声"},
	"vocal":        {"人声", "纯音乐"},
	"tempo":        {"舒缓", "适中", "欢快"},
	"scene":        {"磨耳朵", "安抚", "游戏", "睡前"},
}

func allowed(k, v string) bool { return slices.Contains(choices[k], v) }
func (s *Suggestion) field(k string) *string {
	switch k {
	case "language":
		return &s.Language
	case "content_type":
		return &s.ContentType
	case "vocal":
		return &s.Vocal
	case "tempo":
		return &s.Tempo
	case "scene":
		return &s.Scene
	}
	return nil
}
func (s Suggestion) empty() bool {
	s.Index = 0
	s.Confidence = 0
	return s == Suggestion{}
}

func marker(source string, labels []string) string {
	found := ""
	for _, label := range labels {
		if !strings.Contains(source, label) {
			continue
		}
		if found != "" {
			return ""
		}
		found = label
	}
	return found
}
func evidence(row Metadata) Suggestion {
	var s Suggestion
	if row.Story {
		s.Question = storyQuestion(row.Title, "")
	}
	text := strings.Join([]string{row.Title, row.Group, row.Album, row.Genre}, "|")
	if strings.ContainsAny(text, "非不无未没") {
		return s
	}
	if row.Genre == "" {
		s.Genre = marker(text, []string{"轻音乐", "摇篮曲", "古典钢琴", "爵士", "自然白噪音"})
	}
	text = strings.NewReplacer("中英双语", "双语", "英语", "英文", "汉语", "中文", "国语", "中文", "其他语言", "语言=其他").Replace(text)
	for k, labels := range choices {
		*s.field(k) = marker(text, labels)
	}
	if s.Language == "其他" && !strings.Contains(text, "语言=其他") {
		s.Language = ""
	}
	if s.Vocal == "纯音乐" {
		s.Language = ""
	}
	return s
}
