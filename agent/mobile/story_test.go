package mobile

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

type blockedPlayback struct {
	waiting chan struct{}
	release chan struct{}
}

func (g *blockedPlayback) AwaitPlayback(_ int64) bool {
	close(g.waiting)
	<-g.release
	return true
}

func TestCloudStory(t *testing.T) {
	raw, err := os.ReadFile("../../config/deepseek.yaml")
	check(t, err)
	for _, mode := range []string{"listen", "speak", "explore", "cancel", "queued", "offline"} {
		t.Run(mode, func(t *testing.T) {
			stage := mode
			if mode == "cancel" || mode == "queued" || mode == "offline" {
				stage = "listen"
			}
			s := &sink{make(chan event, 32), make(chan []byte, 32)}
			e, err := OpenVoice(string(raw), []byte("test"), stage, s)
			check(t, err)
			usage := new(testUsage)
			check(t, e.SetUsageSink(usage))
			topic := map[string]string{"listen": "自动", "speak": "小鸭坐火车，睡前"}[stage]
			if topic == "" {
				topic = "月亮"
			}
			var chat, synth atomic.Int32
			first := make(chan struct{})
			stopped := make(chan struct{})
			const start = "月亮醒了。"
			const rest = "小猫抬起头。喵，晚安呀。"
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				body, _ := io.ReadAll(r.Body)
				switch r.URL.Path {
				case "/chat/completions":
					chat.Add(1)
					var req struct {
						Messages []struct{ Content string }
						Tools    []any
						Thinking struct{ Type string }
					}
					hint := map[string]string{"listen": "听声音", "speak": "学说话", "explore": "侧重探索"}[stage]
					if json.Unmarshal(body, &req) != nil || len(req.Messages) != 2 || len(req.Tools) != 0 || req.Thinking.Type != "disabled" || !strings.Contains(req.Messages[0].Content, "儿童安全规则") || !strings.Contains(req.Messages[0].Content, hint) || req.Messages[1].Content != topic {
						t.Error("story must be isolated and use the chosen stage")
					}
					if mode == "offline" {
						w.WriteHeader(503)
						return
					}
					w.Header().Set("Content-Type", "text/event-stream")
					part := func(text string) {
						fmt.Fprintf(w, "data: {\"id\":\"s\",\"object\":\"chat.completion.chunk\",\"model\":\"deepseek-flash\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":%q}}]}\n\n", text)
						w.(http.Flusher).Flush()
					}
					part(start)
					select {
					case <-first:
					case <-r.Context().Done():
						return
					case <-time.After(3 * time.Second):
						t.Error("first sentence blocked")
						return
					}
					if mode == "cancel" {
						select {
						case <-r.Context().Done():
							close(stopped)
						case <-time.After(4 * time.Second):
							t.Error("did not cancel")
						}
						return
					}
					part(rest)
					io.WriteString(w, `data: {"id":"s","object":"chat.completion.chunk","model":"deepseek-flash","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

data: [DONE]

`)
				case "/voice":
					var req struct{ Text string }
					checkText := json.Unmarshal(body, &req)
					want := rest
					if synth.Add(1) == 1 {
						want = start
						close(first)
					}
					if checkText != nil || req.Text != want {
						t.Error("incomplete or repeated speech", req.Text)
					}
					w.Write([]byte{0, 0, 1, 0})
				default:
					t.Error("unexpected request", r.URL.Path)
					w.WriteHeader(403)
				}
			}))
			defer srv.Close()
			defer e.Close()
			e.next.ASR.URL = srv.URL + "/asr"
			e.next.Chat.URL = srv.URL
			e.next.TTS.URL = srv.URL + "/voice"
			if e.StartStory(1, "非法\n输入") == nil {
				t.Fatal("invalid request accepted")
			}
			gate := &blockedPlayback{make(chan struct{}), make(chan struct{})}
			if mode == "queued" {
				check(t, e.SetPlaybackGate(gate))
			}
			check(t, e.StartStory(1, topic))
			if mode == "queued" {
				select {
				case <-gate.waiting:
				case <-time.After(4 * time.Second):
					close(gate.release)
					t.Fatal("missing playback gate")
				}
				e.Cancel(1)
				close(gate.release)
				time.Sleep(30 * time.Millisecond)
				if synth.Load() != 1 {
					t.Fatal("synthesized text queued behind a cancelled sentence")
				}
				return
			}
			if e.SubmitText(1, "下一首") == nil {
				t.Fatal("accepted input on a sealed turn")
			}
			if mode == "cancel" {
				select {
				case <-s.pcm:
					e.Cancel(1)
				case <-time.After(4 * time.Second):
					t.Fatal("no audio")
				}
				select {
				case <-stopped:
				case <-time.After(4 * time.Second):
					t.Fatal("request still active")
				}
				if synth.Load() != 1 {
					t.Fatal("extra TTS request")
				}
				return
			}
			log := collect(t, e, s, 1)
			if chat.Load() != 1 || strings.Contains(log, "command=") || strings.Contains(log, "listening=") {
				t.Fatal(log)
			}
			if mode == "offline" {
				if synth.Load() != 0 || !strings.Contains(log, "error=") {
					t.Fatal(log)
				}
			} else if usage.stories.Load() != 1 || usage.turns.Load() != 0 || synth.Load() != 2 || len(s.pcm) != 2 || log != "story_line="+start+";story_line="+rest+";done=<nil>;" {
				t.Fatal(log)
			}
		})
	}
}

func TestSpeechBreak(t *testing.T) {
	if !speechBreak('。', true, 3) || speechBreak('，', true, 3) || !speechBreak('，', true, 14) || speechBreak('。', false, 5) || !speechBreak('。', false, 18) || !speechBreak('，', false, 26) || speechBreak('猫', false, 42) {
		t.Fatal("unexpected split")
	}
}
