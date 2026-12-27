package skills

import (
	"strings"
	"testing"
)

func TestPrompts(t *testing.T) {
	for _, band := range []string{"baby", "words", "phrases", "curious", "older"} {
		p, ok := New(band, "english,why,speak,storybook")
		if !ok || p.Hint("你好") != "" || p.Base() == "" || !strings.Contains(p.Story("listen"), p.Base()) {
			t.Fatal(band)
		}
		for q, word := range map[string]string{"为什么会下雨": "十万个为什么", "猫的英文怎么说": "英语启蒙", "学说话": "不催跟读"} {
			if !strings.Contains(p.Hint(q), word) {
				t.Fatal(q)
			}
		}
	}
	p, _ := New("", "")
	if p.Hint("学英语") != "" || !strings.Contains(p.Base(), "关闭") || !strings.Contains(p.Base(), "已关闭云故事") || p.Enabled("storybook") {
		t.Fatal("opt-out")
	}
}

func TestStoryAgeOverridesStage(t *testing.T) {
	for band, want := range map[string]string{"baby": "60～90", "words": "80～110", "phrases": "100～130", "curious": "130～160", "older": "150～180", "": "130～160"} {
		p, _ := New(band, "storybook")
		if !strings.Contains(p.Story("explore"), want) {
			t.Fatal(band, p.Story("explore"))
		}
	}
}
