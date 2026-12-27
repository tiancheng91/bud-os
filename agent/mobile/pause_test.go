package mobile

import (
	"bud/config"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
)

// Fake the model's decision at the HTTP boundary, never in the local rule table.
func TestPauseUsesModel(t *testing.T) {
	var requests atomic.Int32
	var offer atomic.Bool
	var decide atomic.Bool
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests.Add(1)
		var req struct {
			Tools    []struct{ Function struct{ Name string } }
			Thinking struct{ Type string }
		}
		if json.NewDecoder(r.Body).Decode(&req) != nil || req.Thinking.Type != "disabled" {
			t.Error("invalid request")
		}
		found := false
		for _, tool := range req.Tools {
			switch tool.Function.Name {
			case "pause_media":
				found = true
			case "search_library":
			default:
				t.Errorf("unexpected tool %s", tool.Function.Name)
			}
		}
		if found != offer.Load() {
			t.Error("wrong pause permission")
		}
		w.Header().Set("Content-Type", "text/event-stream")
		if decide.Load() {
			fmt.Fprint(w, "data: "+`{"id":"f","object":"chat.completion.chunk","model":"deepseek-flash","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"t1","type":"function","function":{"name":"pause_media","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}`+"\n\n")
		} else {
			fmt.Fprint(w, "data: "+`{"id":"f","object":"chat.completion.chunk","model":"deepseek-flash","choices":[{"index":0,"delta":{"role":"assistant","content":"嗯？"},"finish_reason":"stop"}]}`+"\n\n")
		}
		fmt.Fprint(w, "data: [DONE]\n\n")
	}))
	defer srv.Close()
	e, s := setup(t)
	e.next.Chat = config.Target{URL: srv.URL, Service: config.Service{Provider: "deepseek", Model: "deepseek-flash"}}
	dir := t.TempDir()
	for i, c := range []struct {
		q                     string
		active, offer, decide bool
	}{
		{"关闭音乐", true, true, true}, {"退出儿歌", true, true, true}, {"取消播放", true, true, true},
		{"把歌关了吧", true, true, true}, {"让音乐休息一下", true, true, true},
		{"关闭儿歌", true, true, true}, {"关闭儿歌", true, true, false},
		{"为什么要暂停音乐？", true, false, false}, {"退出聊天", true, false, false},
		{"取消暂停", true, false, false}, {"暂停", false, false, false},
	} {
		id := int64(i + 1)
		offer.Store(c.offer)
		decide.Store(c.decide)
		before := requests.Load()
		check(t, e.StartMediaTurn(id, dir, c.active))
		check(t, e.SubmitText(id, c.q))
		log := collect(t, e, s, id)
		if requests.Load()-before != 1 || !strings.Contains(log, "done=") || strings.Contains(log, "op:pause") != c.decide || c.decide && (strings.Count(log, "command=") != 1 || strings.Contains(log, "text=") || strings.Contains(log, "brief=")) {
			t.Fatalf("%q calls=%d log=%s", c.q, requests.Load()-before, log)
		}
	}
}

func TestExplicitPauseSkipsChat(t *testing.T) {
	e, s := setup(t)
	dir := t.TempDir()
	for i, q := range []string{"暂停", "停止播放", "暂停故事", "暂停儿歌"} {
		id := int64(i + 1)
		check(t, e.StartMediaTurn(id, dir, true))
		check(t, e.SubmitText(id, q))
		log := collect(t, e, s, id)
		if strings.Count(log, "op:pause") != 1 || !strings.Contains(log, "receipt=ok") || strings.Contains(log, "text=") || strings.Contains(log, "brief=") {
			t.Fatal(log)
		}
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if _, history := e.window.Snapshot(); len(history) != 0 {
		t.Fatal("local pause entered chat history")
	}
}
