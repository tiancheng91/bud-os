package mobile

import (
	"bud/tools"
	"strings"
	"testing"
)

func TestD10SilentControls(t *testing.T) {
	e, sink := setup(t)
	dir := t.TempDir()
	var id int64
	for event, queries := range map[string][]string{
		"stop_all":  {"关闭音乐", "退出播放", "停止播放", "请把歌关了吧。", "你好芽芽，关掉儿歌！", "安静", "闭嘴", "别放了", "不听了", "停止播放音乐"},
		"pause_now": {"暂停", "暂停一下", "暂停播放", "先把儿歌停一停", "让音乐休息一下"},
		"sleep_now": {"休息吧", "睡觉吧", "关闭芽芽"},
	} {
		for _, q := range queries {
			for _, playing := range []bool{false, true} {
				id++
				check(t, e.StartButtonTurn(id, dir, playing, true))
				check(t, e.SubmitText(id, q))
				log := collect(t, e, sink, id)
				if !strings.Contains(log, event+"=") || !strings.Contains(log, "done=") || strings.Count(log, ";") != 3 {
					t.Fatalf("%q %s", q, log)
				}
			}
		}
	}
	for _, q := range []string{"不要停止播放", "为什么关闭音乐", "播放《安静》", "妈妈说停止播放", "别停", "安静的音乐", "关闭音乐再放故事", "暂停吗？"} {
		if d10Control(q) != "" {
			t.Fatal(q)
		}
	}
}

func TestD10FavoriteFilter(t *testing.T) {
	a := tools.Action{Op: "search_library", Category: "music", Favorite: true}
	if got := d10Filter("我收藏了几首儿歌？", a); got.Category != "kids" || !got.Favorite {
		t.Fatal(got)
	}
	if d10Filter("我收藏了几首音乐？", a) != a {
		t.Fatal("music category changed")
	}
}
