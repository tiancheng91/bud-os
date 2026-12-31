package mobile

import (
	"bud/config"
	"bud/tools"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
)

func TestSharedControls(t *testing.T) {
	var requests atomic.Int32
	var choice atomic.Value
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests.Add(1)
		var req struct {
			Tools []struct{ Function struct{ Name, Description string } }
		}
		if json.NewDecoder(r.Body).Decode(&req) != nil || len(req.Tools) != 1 || req.Tools[0].Function.Name != "media_control" || !strings.Contains(req.Tools[0].Function.Description, "往下播") {
			t.Error("expected isolated control decision")
		}
		args, _ := json.Marshal(map[string]string{"action": choice.Load().(string)})
		w.Header().Set("Content-Type", "text/event-stream")
		fmt.Fprintf(w, "data: "+`{"id":"f","object":"chat.completion.chunk","model":"deepseek-flash","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"t1","type":"function","function":{"name":"media_control","arguments":%q}}]},"finish_reason":"tool_calls"}]}`+"\n\ndata: [DONE]\n\n", args)
	}))
	defer srv.Close()
	e, s := setup(t)
	e.next.Chat = config.Target{URL: srv.URL, Service: config.Service{Provider: "deepseek", Model: "deepseek-flash"}}
	dir := t.TempDir()
	for i, c := range []struct{ q, action, want string }{
		{"别放音乐了，换个故事", "", "text=没有执行操作"}, {"关掉音乐再放故事", "", "text=没有执行操作"},
		{"关闭音乐", "", "stop_all="}, {"停止播放", "", "stop_all="}, {"暂停", "", "pause_now="},
		{"停止播放音乐", "stop", "stop_all="}, {"关闭儿歌", "stop", "stop_all="}, {"关掉故事", "stop", "stop_all="},
		{"退出播放", "stop", "stop_all="}, {"让音乐休息一下", "pause", "pause_now="},
		{"接着刚才的放", "resume", "op:resume"}, {"来首别的", "next", "op:next"},
		{"我想听前面那一首", "previous", "op:prev"}, {"切回上一曲", "previous", "op:prev"}, {"芽芽去休息吧", "sleep", "sleep_now="},
	} {
		id := int64(i + 1)
		choice.Store(c.action)
		before := requests.Load()
		check(t, e.StartMediaTurn(id, dir, true))
		check(t, e.SubmitText(id, c.q))
		log := collect(t, e, s, id)
		if (requests.Load()-before == 1) != (c.action != "") || !strings.Contains(log, c.want) || strings.Contains(log, "text=") != strings.HasPrefix(c.want, "text=") || strings.Contains(log, "brief=") {
			t.Fatalf("%q %s", c.q, log)
		}
	}
}

func TestFavoriteFilter(t *testing.T) {
	a := tools.Action{Op: "search_library", Category: "music", Favorite: true}
	if got := mediaFilter("我收藏了几首儿歌？", a); got.Category != "kids" || !got.Favorite {
		t.Fatal(got)
	}
	if mediaFilter("我收藏了几首音乐？", a) != a {
		t.Fatal("music category changed")
	}
}
