package tools

import (
	"strings"
	"testing"
)

func TestCatalogRules(t *testing.T) {
	for phrase, want := range map[string]Action{
		"播放专辑小星星":        {Op: "play_match", Album: "小星星"},
		"你好芽芽，播放专辑《小星星》": {Op: "play_match", Album: "小星星"},
		"放点轻音乐":          {Op: "play_match", Genre: "轻音乐"},
		"放爵士风格的音乐":       {Op: "play_match", Genre: "爵士"},
		"播放周杰伦的歌":        {Op: "play_match", Artist: "周杰伦"},
		"请播放歌曲小星星":       {Op: "play_match", Title: "小星星"},
		"播放《小星星》":        {Op: "play_match", Title: "小星星"},
		"查看曲库":           {Op: "search_library"},
		"有哪些儿歌？":         {Op: "search_library", Category: "kids"},
		"周杰伦有哪些歌？":       {Op: "search_library", Artist: "周杰伦"},
		"下一首":            {Op: "next"},
		"你好芽芽，放儿歌":       {Op: "play_category", Category: "kids"},
		"声音小一点":          {Op: "quieter"},
		"再听一遍":           {Op: "repeat"},
		"晚安":             {Op: "sleep"},
	} {
		got, blocked := Rule(phrase)
		if blocked || !got.Valid() || got != want {
			t.Errorf("%q got %+v blocked=%v want %+v", phrase, got, blocked, want)
		}
	}
}
func TestNoAmbiguousPlayback(t *testing.T) {
	for _, phrase := range []string{"不要切下一首", "别放轻音乐", "不要放轻音乐", "别播放《小星星》", "下一首然后暂停", "暂停和继续", "播放歌曲小星星，下一首", "播放《一》《二》", "“下一首”", "他说播放歌曲小星星", "放点轻音乐或者故事", "播放专辑", "播放http://example.com"} {
		a, blocked := Rule(phrase)
		if a.Valid() || !blocked {
			t.Errorf("unsafe command %q got %+v blocked=%v", phrase, a, blocked)
		}
	}
	for _, phrase := range []string{"为什么月亮和太阳不一样？", "音乐和儿歌有什么不同？", "放学了", "小朋友和小树", "播放音乐有什么好处？", "妈妈说为什么不能暂停？", "下一首是什么意思？", "月亮为什么弯弯的？"} {
		a, blocked := Rule(phrase)
		if blocked || a.Valid() || PlaybackRequest(phrase) {
			t.Errorf("unexpected control %q got %+v blocked=%v", phrase, a, blocked)
		}
	}
}
func TestSelectors(t *testing.T) {
	for _, a := range []Action{
		{Op: "play_match"}, {Op: "search_library", Category: "../music"}, {Op: "open"},
		{Op: "next", Genre: "轻音乐"}, {Op: "play_category", Artist: "孩子"},
		{Op: "play_match", Title: "foo\nbar"}, {Op: "play_match", Artist: strings.Repeat("词", 65)},
	} {
		if a.Valid() {
			t.Errorf("invalid selector %+v accepted", a)
		}
	}
	if !(Action{Op: "play_match", Category: "music", Genre: "流行", Artist: "歌手", Album: "专辑", Title: "曲名"}).Valid() {
		t.Fatal("compound selector rejected")
	}
}

func TestListeningRequests(t *testing.T) {
	for _, r := range []struct {
		q string
		a Action
	}{
		{"播放我喜欢的歌", Action{Op: "play_match", Favorite: true}},
		{"猜你喜欢", Action{Op: "recommend"}},
		{"放点我喜欢的儿歌", Action{Op: "play_match", Category: "kids", Favorite: true}},
		{"播放收藏的英文儿歌", Action{Op: "play_match", Category: "kids", Favorite: true, Language: "英文"}},
		{"有哪些英文儿歌？", Action{Op: "search_library", Category: "kids", Language: "英文"}},
		{"放点舒缓的英文儿歌", Action{Op: "play_match", Language: "英文", Tempo: "舒缓", Category: "kids"}},
		{"播放磨耳朵的儿歌", Action{Op: "play_match", Scene: "磨耳朵", Category: "kids"}},
	} {
		a, b := Rule(r.q)
		if b || a != r.a {
			t.Error(r.q, a, b)
		}
	}
}

func TestVolumeCommands(t *testing.T) {
	for _, v := range []struct {
		phrase, target, change string
		level                  int
	}{
		{"你好芽芽，请把系统音量调到百分之三十五。", "media", "set", 35},
		{"把 AI 音量设置为 20%", "voice", "set", 20},
		{"把你的声音调到一半", "voice", "set", 50},
		{"语音音量百分之十", "voice", "set", 10},
		{"声音设为百分之十二", "media", "set", 12},
		{"音量设到100％", "media", "set", 100},
		{"音量设为0%", "media", "set", 0},
		{"音乐声音调小", "media", "down", -1},
		{"芽芽说话小声点", "voice", "down", -1},
		{"你说话大声一点", "voice", "up", -1},
		{"朗读静音", "voice", "mute", -1},
		{"取消静音", "media", "unmute", -1},
	} {
		a, b := Rule(v.phrase)
		if b || !a.Valid() || a.Op != "volume" || a.Target != v.target || a.Change != v.change || (v.level < 0 && a.Percent != nil) || (v.level >= 0 && (a.Percent == nil || *a.Percent != v.level)) {
			t.Errorf("wrong volume routing %s: %+v", v.phrase, a)
		}
	}
	for _, s := range []string{"把音量调到101%", "音量-1%", "音量百分之一百一", "不要静音", "“取消静音”", "静音然后下一首", "声音大一点吗", "关闭闹钟声音", "音量是什么", "我不要把音量调大", "音量50%和下一首", "音量调到1e2%", "大一点", "声音调成百分之五点五"} {
		a, _ := Rule(s)
		if a.Valid() || PlaybackRequest(s) {
			t.Errorf("unauthorized adjustment %q %+v", s, a)
		}
	}
}

func TestDirectPause(t *testing.T) {
	for _, q := range []string{"暂停", "停止播放", "请暂停音乐", "暂停儿歌", "暂停故事", "暂停播放。"} {
		if !DirectPause(q) {
			t.Error(q)
		}
	}
	for _, q := range []string{"不要暂停", "取消暂停", "为什么暂停音乐", "他说暂停", "暂停吗", "暂停然后下一首", "“暂停”", "播放《暂停》", "让音乐休息一下"} {
		if DirectPause(q) {
			t.Error(q)
		}
	}
}

func TestPauseRequiresPlaybackGrant(t *testing.T) {
	for _, text := range []string{"退出儿歌", "暂停", "停止播放", "关闭音乐", "取消播放", "暂停播放", "暂停儿歌", "关掉故事"} {
		if a, blocked := Rule(text); a.Valid() || blocked || !MayOfferPause(text) {
			t.Fatal(text, a, blocked)
		}
	}
	for _, text := range []string{"不要关闭音乐", "别暂停", "取消暂停", "退出聊天", "为什么暂停音乐", "妈妈说关闭儿歌", "播放《暂停》"} {
		if MayOfferPause(text) {
			t.Fatal(text)
		}
	}
}

func TestStoryTopic(t *testing.T) {
	for _, s := range []string{"自动", "一只小鸭第一次坐火车，睡前慢慢讲", "小星星和小熊"} {
		if !(Action{Op: "cloud_story", Note: s}).Valid() {
			t.Fatal(s)
		}
	}
	for _, s := range []string{"", "   ", "http://a.cn", "故事\n回答", "13812345678", "x@y", "/sdcard", "密钥", strings.Repeat("猫", 65)} {
		if (Action{Op: "cloud_story", Note: s}).Valid() {
			t.Fatal(s)
		}
	}
}

func TestLearningRoute(t *testing.T) {
	for _, q := range []string{"陪我学", "陪宝宝玩一会儿", "开始启蒙学习"} {
		a, blocked := Rule(q)
		if blocked || !a.Valid() || a.Op != "learn" || PlaybackRequest(q) {
			t.Fatal(q, a)
		}
	}
	for _, q := range []string{"不要陪我学", "什么是陪我学", "听儿歌"} {
		if a, _ := Rule(q); a.Op == "learn" {
			t.Fatal(q)
		}
	}
}
