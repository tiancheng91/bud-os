// Package skills keeps prompts bundled and bounded. No user-supplied system text.
package skills

import (
	"embed"
	"strings"
)

//go:embed */prompt.txt storybook/styles.txt
var prompts embed.FS

type Profile struct {
	band string
	on   map[string]bool
}

var hints = map[string]string{
	"":        "",
	"baby":    "叠词拟声，一次一个画面，不要求回答。",
	"words":   "学单词：具体名词和动作，重复关键词，不要求回答。",
	"phrases": "用短句串起熟悉场景，一次一个变化。",
	"curious": "举例讲简单因果，不用抽象术语。",
	"older":   "可讲连贯因果、比较和简单规律。",
}

func New(band, csv string) (Profile, bool) {
	if _, ok := hints[band]; !ok {
		return Profile{}, false
	}
	p := Profile{band: band, on: map[string]bool{}}
	if csv != "" {
		for _, s := range strings.Split(csv, ",") {
			switch s {
			case "speak", "english", "why", "clock", "calculator", "reminder", "storybook":
				p.on[s] = true
			default:
				return Profile{}, false
			}
		}
	}
	return p, true
}
func (p Profile) Enabled(id string) bool {
	if p.on == nil {
		return id != "reminder"
	}
	return p.on[id]
}
func read(name string) string { b, _ := prompts.ReadFile(name + "/prompt.txt"); return string(b) }

// Story uses only a coarse band. A manual stage fills in when no birthday is set.
func (p Profile) Story(stage string) string {
	band := p.band
	if band == "" {
		switch stage {
		case "speak":
			band = "phrases"
		case "explore":
			band = "curious"
		default:
			band = "baby"
		}
	}
	styles, _ := prompts.ReadFile("storybook/styles.txt")
	for _, line := range strings.Split(string(styles), "\n") {
		key, style, ok := strings.Cut(line, "|")
		if ok && key == band {
			return read("storybook") + hints[band] + "【篇幅与风格】" + style
		}
	}
	return read("storybook") + hints[band]
}

// Base is stable across questions. Parent restrictions stay at system priority.
func (p Profile) Base() string {
	base := hints[p.band]
	if !p.Enabled("storybook") {
		base += "家长已关闭云故事，不编讲或推荐。"
	}
	var disabled []string
	for _, rule := range []struct{ id, title string }{{"english", "英语启蒙"}, {"speak", "学说话"}, {"why", "十万个为什么"}} {
		if !p.Enabled(rule.id) {
			disabled = append(disabled, rule.title)
		}
	}
	if len(disabled) > 0 {
		base += "家长已关闭「" + strings.Join(disabled, "、") + "」专项教学。保持日常中文聊天。"
	}
	return base
}

// Hint reads at most one bundled teaching prompt for the current question.
func (p Profile) Hint(q string) string {
	for _, rule := range []struct {
		name    string
		matches []string
	}{
		{"english", []string{"英语", "英文", "用英语怎么说"}},
		{"speak", []string{"学说话", "教我说", "跟我说", "学说", "学叫"}},
		{"why", []string{"为什么", "怎么会", "怎么来的", "怎么形成", "是什么", "为啥"}},
	} {
		for _, word := range rule.matches {
			if strings.Contains(q, word) {
				if !p.Enabled(rule.name) {
					return ""
				}
				return read(rule.name)
			}
		}
	}
	return ""
}
