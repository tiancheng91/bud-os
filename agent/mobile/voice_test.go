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
		name, key, voice string
		ok               bool
	}{
		{"deepseek", "", "", false}, {"deepseek", "one", "", true},
		{"deepseek-minimax", "one", "", false}, {"deepseek-minimax", "one", "one", false},
		{"deepseek-minimax", "one", "two", true}, {"mock", "one", "two", false}, {"private-ws", "one", "two", false},
	} {
		raw, err := os.ReadFile("../../config/" + v.name + ".yaml")
		if err != nil {
			t.Fatal(err)
		}
		a, b := []byte(v.key), []byte(v.voice)
		engine, err := OpenVoice(string(raw), a, b, cb)
		if (err == nil) != v.ok || strings.Trim(string(a)+string(b), "\x00") != "" {
			t.Fatal(v.name)
		}
		if v.ok {
			if !engine.next.BackgroundSummary || engine.next.Chat.Thinking || engine.next.ASR.Token != v.key || engine.next.Chat.Token != v.key ||
				v.voice != "" && engine.next.TTS.Token != v.voice {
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

// The exact profiles shipped to Android run against loopback only. Verify
// multipart input, streaming Flash, distinct provider keys and real PCM delivery.
func TestVoiceRoundTrip(t *testing.T) {
	for _, profile := range []string{"deepseek", "deepseek-minimax"} {
		t.Run(profile, func(t *testing.T) {
			raw, err := os.ReadFile("../../config/" + profile + ".yaml")
			check(t, err)
			s := &sink{make(chan event, 32), make(chan []byte, 8)}
			e, err := OpenVoice(string(raw), []byte("one"), []byte("two"), s)
			check(t, err)
			defer e.Close()
			mini := profile == "deepseek-minimax"
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				key := "one"
				if mini && r.URL.Path == "/voice" {
					key = "two"
				}
				if r.Header.Get("Authorization") != "Bearer "+key {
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
					io.WriteString(w, `data: {"id":"x","object":"chat.completion.chunk","model":"deepseek-flash","choices":[{"index":0,"delta":{"role":"assistant","content":"绿色。"},"finish_reason":null}]}

data: {"id":"x","object":"chat.completion.chunk","model":"deepseek-flash","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

data: [DONE]

`)
				case "/voice":
					if mini {
						io.WriteString(w, `data: {"data":{"status":1,"audio":"00000100"}}

data: {"data":{"status":2}}

`)
					} else {
						w.Write([]byte{0, 0, 1, 0})
					}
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
			if !strings.Contains(events, "text=绿色。") || !strings.Contains(events, "done=") || len(s.pcm) != 1 || !bytes.Equal(<-s.pcm, []byte{0, 0, 1, 0}) {
				t.Fatal(events)
			}
		})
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
