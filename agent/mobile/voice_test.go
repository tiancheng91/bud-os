package mobile

import (
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
)

func TestVoiceProfiles(t *testing.T) {
	cb := &sink{}
	for _, v := range []struct {
		name, key string
		ok        bool
	}{
		{"deepseek", "", false}, {"deepseek", "one", true},
		{"mock", "one", false}, {"private-ws", "one", false},
	} {
		raw, err := os.ReadFile("../../config/" + v.name + ".yaml")
		if err != nil {
			t.Fatal(err)
		}
		a := []byte(v.key)
		engine, err := OpenVoice(string(raw), a, "listen", cb)
		if (err == nil) != v.ok || strings.Trim(string(a), "\x00") != "" {
			t.Fatal(v.name)
		}
		if v.ok {
			if !engine.next.BackgroundSummary || engine.next.Chat.Thinking || engine.next.ASR.Token != v.key || engine.next.Chat.Token != v.key ||
				engine.next.TTS.Token != v.key {
				t.Fatal("credential routing")
			}
			engine.Close()
		}
	}
}
func TestLocalCommands(t *testing.T) {
	for _, s := range []string{"猜你喜欢", "小星星", "播放舒缓的儿歌"} {
		if v, err := LibraryCommand(s); err != nil || !strings.Contains(v, "op") {
			t.Fatal(s, err)
		}
	}
	for _, s := range []string{"", "不要播放下一首", "播放../a"} {
		if _, err := LibraryCommand(s); err == nil {
			t.Fatal(s)
		}
	}
}

// The exact profile shipped to Android runs against loopback only. Verify
// multipart input, streaming Flash, one credential and real PCM delivery.
func TestVoiceRoundTrip(t *testing.T) {
	raw, err := os.ReadFile("../../config/deepseek.yaml")
	check(t, err)
	s := &sink{make(chan event, 32), make(chan []byte, 8)}
	e, err := OpenVoice(string(raw), []byte("one"), "explore", s)
	check(t, err)
	defer e.Close()
	spoken := make(chan string, 8)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer one" {
			t.Error("wrong authorization")
		}
		switch r.URL.Path {
		case "/asr":
			f, _, err := r.FormFile("file")
			if err != nil {
				t.Error(err)
				w.WriteHeader(400)
				return
			}
			f.Close()
			io.WriteString(w, `{"text":"小草是什么颜色？"}`)
		case "/chat/completions":
			var in struct {
				Model    string
				Thinking struct{ Type string }
				Stream   bool
			}
			if json.NewDecoder(r.Body).Decode(&in) != nil || in.Model != "deepseek-flash" || !in.Stream || in.Thinking.Type != "disabled" {
				t.Error("wrong model settings")
			}
			w.Header().Set("Content-Type", "text/event-stream")
			io.WriteString(w, `data: {"id":"x","object":"chat.completion.chunk","model":"deepseek-flash","choices":[{"index":0,"delta":{"role":"assistant","content":"绿色。小草会长高。风吹过来。它在摇头呢。小虫躲在下面。"},"finish_reason":null}]}

data: {"id":"x","object":"chat.completion.chunk","model":"deepseek-flash","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

data: [DONE]

`)
		case "/voice":
			var req struct{ Text string }
			if json.NewDecoder(r.Body).Decode(&req) != nil {
				t.Error("invalid TTS")
			}
			spoken <- req.Text
			w.Write([]byte{0, 0, 1, 0})
		default:
			t.Error("unexpected path", r.URL.Path)
			w.WriteHeader(404)
		}
	}))
	defer srv.Close()
	e.next.ASR.URL = srv.URL + "/asr"
	e.next.Chat.URL = srv.URL
	e.next.TTS.URL = srv.URL + "/voice"
	check(t, e.StartTurn(1))
	check(t, e.SubmitWav(1, wav()))
	events := collect(t, e, s, 1)
	if !strings.Contains(events, "text=绿色。") || !strings.Contains(events, "done=") || len(spoken) != 2 || <-spoken+<-spoken != "绿色。小草会长高。风吹过来。它在摇头呢。小虫躲在下面。" || len(s.pcm) != 2 || !bytes.Equal(<-s.pcm, []byte{0, 0, 1, 0}) {
		t.Fatal(events)
	}
}

func TestVolumeBridge(t *testing.T) {
	engine, events := setup(t)
	for i, c := range []struct{ prompt, action string }{
		{"你好芽芽，音量调到百分之二十", "change:set"},
		{"把你的声音调小一点", "target:voice"},
		{"音乐静音", "target:media"},
		{"AI音量调到0%", "percent:0"},
	} {
		id := int64(i + 1)
		check(t, engine.StartTurn(id))
		check(t, engine.SubmitText(id, c.prompt))
		got := collect(t, engine, events, id)
		if strings.Count(got, "command=") != 1 || !strings.Contains(got, "op:volume") || !strings.Contains(got, c.action) || !strings.Contains(got, "receipt=ok") || !strings.Contains(got, "done=") {
			t.Fatalf("wrong action %s %s", c.prompt, got)
		}
	}
}
