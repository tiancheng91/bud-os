package skills

import (
	"strings"
	"testing"
)

func TestPrompts(t *testing.T) {
	for _, band := range []string{"baby", "words", "phrases", "curious", "older"} {
		p, ok := New(band, "english,why,speak,storybook")
		if !ok || p.Hint("你好") == "" || !strings.Contains(p.Story(), p.Hint("你好")) {
			t.Fatal(band)
		}
		for q, word := range map[string]string{"为什么会下雨": "十万个为什么", "猫的英文怎么说": "英语启蒙", "学说话": "不催跟读"} {
			if !strings.Contains(p.Hint(q), word) {
				t.Fatal(q)
			}
		}
	}
	p, _ := New("", "")
	if !strings.Contains(p.Hint("学英语"), "关闭") || p.Enabled("storybook") {
		t.Fatal("opt-out")
	}
}
