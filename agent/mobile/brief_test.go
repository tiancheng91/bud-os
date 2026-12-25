package mobile

import (
	"bud/config"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
	"time"
)

func TestBriefPlayback(t *testing.T) {
	dir := t.TempDir()
	var calls atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var body struct{ Text string }
		if json.NewDecoder(r.Body).Decode(&body) != nil || r.URL.Path != "/tts" {
			t.Error("unexpected provider")
			http.Error(w, "", 400)
			return
		}
		calls.Add(1)
		switch body.Text {
		case "好呀。", "没找到呢。", "有好几首呢。":
			w.Write([]byte{2, 0})
		case "这首放不了。":
			http.Error(w, "", 503)
		case "暂时调不了。":
			time.Sleep(1350 * time.Millisecond)
			w.Write([]byte{3, 0})
		default:
			t.Errorf("unexpected phrase %q", body.Text)
		}
	}))
	defer srv.Close()
	e, s := setup(t)
	e.next.TTS = config.Target{Service: config.Service{Provider: "deepseek", Protocol: "deepseek-tts", Voice: "stella"}, URL: srv.URL + "/tts"}
	for i, c := range []struct {
		input, op, receipt, reply string
		count                     int32
		audio                     int
	}{
		{"你好芽芽，放儿歌。", "play_category", "ready", "好呀。", 1, 1},
		{"换一首。", "next", "pending", "", 1, 0},
		{"声音小一点。", "quieter", "volume:30", "", 1, 0},
		{"播放我的收藏", "play_match", "ready", "好呀。", 1, 1},
		{"播放音乐", "play_category", "pending", "", 1, 0},
		{"播放儿歌", "play_category", "empty", "没找到呢。", 2, 1},
		{"放小星星", "play_match", `{"status":"ambiguous"}`, "有好几首呢。", 3, 1},
		{"放小星星", "play_match", "failed", "这首放不了。", 4, 0},
		{"暂停", "pause", "stopped", "", 4, 0},
		{"继续", "resume", "playing", "", 4, 0},
		{"声音小一点", "quieter", "denied", "暂时调不了。", 5, 0},
		{"放儿歌", "play_category", "ready", "好呀。", 5, 1},
	} {
		id := int64(i + 1)
		check(t, e.StartVoiceTurn(id, dir))
		check(t, e.SubmitText(id, c.input))
		commanded, received := false, false
		reply := ""
		timeout := time.After(3 * time.Second)
	loop:
		for {
			select {
			case ev := <-s.ch:
				if ev.ID != id {
					t.Fatal("stale", ev)
				}
				switch ev.Type {
				case "command":
					data := ev.Payload.(map[string]any)
					if commanded || data["op"] != c.op || len(s.pcm) != 0 {
						t.Fatal(c, ev)
					}
					commanded = true
					check(t, e.SubmitToolResult(id, data["command_id"].(string), c.receipt))
				case "receipt":
					received = true
				case "brief":
					if !received {
						t.Fatal("confirmed too early")
					}
					reply += ev.Payload.(string)
				case "text", "error":
					t.Fatal(c, ev)
				case "done":
					break loop
				}
			case <-timeout:
				t.Fatal("timeout", c)
			}
		}
		if !commanded || !received || reply != c.reply || calls.Load() != c.count || len(s.pcm) != c.audio {
			t.Fatalf("%+v: reply=%q calls=%d pcm=%d", c, reply, calls.Load(), len(s.pcm))
		}
		if c.audio > 0 {
			<-s.pcm
		}
	}
	e.mu.Lock()
	_, h := e.window.Snapshot()
	e.mu.Unlock()
	if len(h) > 0 {
		t.Fatal("commands pollute chat history")
	}
}
