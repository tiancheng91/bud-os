package reminder

import (
	"strings"
	"testing"
	"time"
)

func TestReminders(t *testing.T) {
	for q, n := range map[string]int{"十分钟后提醒我带好小水杯和绘本去小区花园里跟小朋友一起玩": 600, "倒计时10秒": 10, "半小时后叫我": 1800, "一个半小时后提醒我": 5400, "请帮我倒计时 3 分 10 秒": 190, "24小时后提醒我": 86400, "10分钟后提醒我：喝水": 600} {
		a, _, ok := Parse(q)
		if !ok || !a.Valid() || a.Seconds != n {
			t.Fatal(q, a)
		}
	}
	for _, q := range []string{"-10秒后提醒我", "不要十分钟后提醒我", "十分钟后提醒我喝水好吗", "十分钟后提醒我？", "每天三点提醒我", "五分钟后提醒我然后播放儿歌", "倒计时9秒", "25小时后提醒我", "26:99提醒我", "如果十分钟后提醒我", "“取消提醒”", "十分钟后提醒我十分钟后提醒我"} {
		if a, _, _ := Parse(q); a.Valid() {
			t.Fatal(q, a)
		}
	}
}

func TestPlan(t *testing.T) {
	now := time.Date(2024, 2, 29, 23, 45, 0, 0, time.FixedZone("CN", 8*3600))
	var items []Task
	plan := func(q string) Plan {
		a, _, ok := Parse(q)
		if !ok {
			t.Fatal(q)
		}
		return Decide(a, items, now)
	}
	for q, d := range map[string]int{"十分钟后提醒我": 600, "明天零点提醒我": 900, "零点半提醒我": 2700, "今天14:30提醒我": 0} {
		got := plan(q)
		if d == 0 && got.Due != 0 || d > 0 && got.Due != now.Add(time.Duration(d)*time.Second).UnixMilli() {
			t.Fatal(q, got)
		}
	}
	items = []Task{{"one", now.Add(time.Hour).UnixMilli(), "看书"}, {"two", now.Add(10 * time.Minute).UnixMilli(), "喝水"}}
	if plan("十分钟后提醒我喝水").Due != 0 || plan("取消提醒").Cancel != "" || plan("取消喝水提醒").Cancel != "two" || !strings.Contains(plan("还有哪些提醒").Reply, "喝水还有10分") {
		t.Fatal("dedupe, select or cancel")
	}
	items = append(items, items[0], items[0], items[0])
	if plan("倒计时三分钟").Due != 0 || plan("取消看书提醒").Cancel != "" {
		t.Fatal("limit or ambiguity")
	}
}
