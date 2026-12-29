package mobile

import (
	"bud/config"
	"bud/providers"
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"github.com/coder/websocket"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

type event struct {
	ID      int64 `json:"turn_id"`
	Seq     int64
	Type    string
	Payload any
}
type sink struct {
	ch  chan event
	pcm chan []byte
}

func (s *sink) OnEvent(raw string) {
	var ev event
	if json.Unmarshal([]byte(raw), &ev) != nil {
		panic(raw)
	}
	s.ch <- ev
}
func (s *sink) OnPCM(id int64, b []byte) { s.pcm <- b }
func setup(t *testing.T) (*Engine, *sink) {
	s := &sink{make(chan event, 256), make(chan []byte, 32)}
	b, e := os.ReadFile("../../config/mock.yaml")
	if e != nil {
		t.Fatal(e)
	}
	a, e := Init(string(b), s)
	if e != nil {
		t.Fatal(e)
	}
	t.Cleanup(a.Close)
	return a, s
}
func check(t *testing.T, e error) {
	t.Helper()
	if e != nil {
		t.Fatal(e)
	}
}
func collect(t *testing.T, a *Engine, s *sink, id int64) string {
	t.Helper()
	var seq int64
	var log string
	timer := time.After(5 * time.Second)
	for {
		select {
		case v := <-s.ch:
			if v.ID != id {
				continue
			}
			if v.Seq != seq+1 {
				t.Fatal(v)
			}
			seq++
			log += fmt.Sprintf("%s=%v;", v.Type, v.Payload)
			if v.Type == "command" {
				k := v.Payload.(map[string]any)["command_id"].(string)
				check(t, a.SubmitToolResult(id, k, "ok"))
				if a.SubmitToolResult(id, k, "ok") == nil {
					t.Fatal("duplicate ack")
				}
			}
			if v.Type == "error" || v.Type == "done" {
				return log
			}
		case <-timer:
			t.Fatal("timeout: " + log)
		}
	}
}
func TestBridge(t *testing.T) {
	a, s := setup(t)
	for i, c := range []struct{ q, want string }{
		{"月亮为什么弯弯的？", "text=月亮绕着地球转，;text=我们看到的亮面会变化。;done"},
		{"测试切歌", "receipt=ok;text=已收到播放器回执。;done"},
		{"你好芽芽，回到首页。", "home=<nil>;done"},
		{"你好芽芽，陪我学", "op:learn"}, {"测试异常", "error=unavailable"}, {"你好芽芽，放儿歌", "op:play_category"},
		{"不要换下一首", "没有执行操作"}, {"你好芽芽", "empty="}, {"暂停然后下一首", "没有执行操作"}, {"“下一首”", "没有执行操作"},
	} {
		id := int64(i + 1)
		check(t, a.StartTurn(id))
		check(t, a.SubmitText(id, c.q))
		if a.SubmitText(id, c.q) == nil {
			t.Fatal("duplicate")
		}
		got := collect(t, a, s, id)
		if !strings.Contains(got, c.want) {
			t.Fatalf("%s -> %s", c.q, got)
		}
	}
}
func TestCancelTimeoutAndHotSwap(t *testing.T) {
	a, s := setup(t)
	a.timeout = 90 * time.Millisecond
	check(t, a.StartTurn(1))
	check(t, a.SubmitText(1, "测试等待"))
	for (<-s.ch).Type != "final" {
	}
	a.Cancel(1)
	if a.SubmitText(1, "下一首") == nil || a.StartTurn(1) == nil {
		t.Fatal("stale")
	}
	check(t, a.StartTurn(2))
	raw, _ := os.ReadFile("../../config/mock.yaml")
	check(t, a.Configure(strings.Replace(string(raw), "revision: 1", "revision: 2", 1), "", "{}", false, false, false))
	if a.Configure(string(raw), "", "{}", false, false, false) == nil || a.Configure("oops: true", "", "{}", true, true, true) == nil {
		t.Fatal("rollback")
	}
	a.mu.Lock()
	ok := a.next.Revision == 2 && a.current.plan.Revision == 1
	a.mu.Unlock()
	if !ok {
		t.Fatal("non atomic")
	}
	if got := collect(t, a, s, 2); !strings.Contains(got, "error=timeout") {
		t.Fatal(got)
	}
	select {
	case v := <-s.ch:
		t.Fatal("late", v)
	case <-time.After(25 * time.Millisecond):
	}
	a.Close()
	if a.StartTurn(3) == nil {
		t.Fatal("reopened")
	}
}
func wav() []byte {
	b := make([]byte, 684)
	copy(b, "RIFF")
	copy(b[8:], "WAVEfmt ")
	copy(b[36:], "data")
	for i, v := range map[int]uint32{4: 676, 16: 16, 20: 65537, 24: 16000, 28: 32000, 32: 1048578, 40: 640} {
		binary.LittleEndian.PutUint32(b[i:], v)
	}
	return b
}
func socket(t *testing.T, w http.ResponseWriter, r *http.Request, scenario string) {
	c, e := websocket.Accept(w, r, nil)
	if e != nil {
		t.Error(e)
		return
	}
	defer c.CloseNow()
	ctx, stop := context.WithTimeout(r.Context(), 3*time.Second)
	defer stop()
	_, b, e := c.Read(ctx)
	var first map[string]any
	if e != nil || json.Unmarshal(b, &first) != nil || first["mode"] != "2pass" || first["audio_fs"] != float64(16000) || first["is_speaking"] != true || first["wav_format"] != "pcm" || fmt.Sprint(first["chunk_size"]) != "[5 10 5]" {
		t.Error(string(b))
		return
	}
	id := first["wav_name"].(string)
	send := func(v map[string]any) {
		v["wav_name"] = id
		b, _ := json.Marshal(v)
		c.Write(ctx, websocket.MessageText, b)
	}
	kind, b, e := c.Read(ctx)
	if e != nil || kind != websocket.MessageBinary || !bytes.Equal(b, make([]byte, 640)) {
		t.Error("PCM")
		return
	}
	send(map[string]any{"mode": "2pass-online", "is_final": true, "text": "下一首"})
	_, b, e = c.Read(ctx)
	if e != nil || string(b) != `{"is_speaking":false}` {
		t.Error("finish", e)
		return
	}
	if scenario == "drop" {
		return
	}
	if scenario == "timeout" {
		c.Read(ctx)
		return
	}
	seg := func(i, rev int, v string) {
		send(map[string]any{"mode": "2pass-offline", "segment_id": i, "revision": rev, "text": v})
	}
	n := 1
	switch scenario {
	case "negative":
		seg(0, 1, "不要换下一首")
	case "once":
		seg(1, 2, "一首")
		seg(0, 1, "下")
		seg(1, 1, "错")
		seg(0, 1, "下")
		n = 2
	case "missing":
		seg(1, 1, "下一首")
		n = 2
	default:
		seg(0, 1, "月亮为什么弯弯的？")
	}
	end := map[string]any{"mode": "end", "end": true, "segment_count": n}
	send(end)
	send(end)
	c.Read(ctx)
}
func TestSpeechMatrix(t *testing.T) {
	for _, asr := range []string{"deepseek-asr", "openai-transcription", "funasr-websocket"} {
		for _, voice := range []string{"deepseek-tts", "lan-tts"} {
			t.Run(asr+"_"+voice, func(t *testing.T) { runSpeech(t, asr, voice, "normal") })
		}
	}
}
func TestSegments(t *testing.T) {
	for _, s := range []string{"once", "negative", "missing", "drop", "timeout"} {
		t.Run(s, func(t *testing.T) { runSpeech(t, "funasr-websocket", "lan-tts", s) })
	}
}
func runSpeech(t *testing.T, asr, voice, scenario string) {
	a, s := setup(t)
	var calls, synth atomic.Int32
	path := map[string]string{"deepseek-asr": "/v1/tools/asr", "openai-transcription": "/v1/audio/transcriptions", "funasr-websocket": "/ws"}[asr]
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls.Add(1)
		if r.URL.Path == "/v1/tools/tts" {
			synth.Add(1)
			var j map[string]string
			json.NewDecoder(r.Body).Decode(&j)
			if r.Method != "POST" || j["voice_id"] != a.next.TTS.Voice || j["format"] != "pcm" || j["text"] != "月亮绕着地球转，我们看到的亮面会变化。" || r.Header.Get("Authorization") != "Bearer "+voice {
				t.Error("tts", j)
			}
			w.Write([]byte{1})
			w.(http.Flusher).Flush()
			w.Write([]byte{2, 3, 4})
			return
		}
		if r.URL.Path != path || r.Header.Get("Authorization") != "Bearer "+asr {
			t.Error("routing")
			return
		}
		if path == "/ws" {
			socket(t, w, r, scenario)
			return
		}
		f, _, err := r.FormFile("file")
		if err != nil {
			t.Error(err)
			return
		}
		defer f.Close()
		b, _ := io.ReadAll(f)
		if !bytes.Equal(b, wav()) || r.Method != "POST" {
			t.Error("wav")
		}
		if asr == "openai-transcription" {
			if r.FormValue("model") != "sensevoice" || r.FormValue("response_format") != "verbose_json" {
				t.Error("form")
			}
		} else if len(r.MultipartForm.Value) > 0 {
			t.Error("unexpected fields")
		}
		fmt.Fprint(w, `{"text":"月亮为什么弯弯的？","duration_ms":20}`)
	}))
	defer server.Close()
	usage := new(testUsage)
	check(t, a.SetUsageSink(usage))
	a.next.ASR = config.Target{Service: config.Service{Protocol: asr, Model: "sensevoice", Chunk: []int{5, 10, 5}}, URL: server.URL + path, Token: asr}
	if path == "/ws" {
		a.next.ASR.URL = "ws" + a.next.ASR.URL[4:]
	}
	a.next.TTS = config.Target{Service: config.Service{Protocol: voice, Voice: map[string]string{"deepseek-tts": "stella", "lan-tts": "Serena"}[voice]}, URL: server.URL + "/v1/tools/tts", Token: voice}
	if scenario == "timeout" {
		a.timeout = 350 * time.Millisecond
	}
	check(t, a.StartTurn(1))
	if path == "/ws" {
		if a.SubmitWav(1, wav()) == nil {
			t.Fatal("mixed mode")
		}
		check(t, a.PushPCM(1, make([]byte, 640)))
		check(t, a.FinishInput(1))
		if a.FinishInput(1) == nil {
			t.Fatal("duplicate finish")
		}
	} else {
		if a.PushPCM(1, make([]byte, 640)) == nil {
			t.Fatal("mixed mode")
		}
		check(t, a.SubmitWav(1, wav()))
	}
	got := collect(t, a, s, 1)
	t.Log(got)
	if scenario == "normal" {
		if usage.turns.Load() != 1 || (asr == "deepseek-asr" && usage.asrMillis.Load() != 20) {
			t.Fatal("unexpected metered ASR or turns")
		}
		var pcm []byte
		for len(s.pcm) > 0 {
			pcm = append(pcm, (<-s.pcm)...)
		}
		if !bytes.Equal(pcm, []byte{1, 2, 3, 4}) || synth.Load() != 1 || calls.Load() != 2 || !strings.Contains(got, "done=") {
			t.Fatal("wrong audio", pcm)
		}
	} else {
		if calls.Load() != 1 || synth.Load() != 0 {
			t.Fatal("fallback")
		}
		if scenario == "once" {
			if strings.Count(got, "command=") != 1 || strings.Count(got, "final=") != 1 || !strings.Contains(got, "op:next") {
				t.Fatal(got)
			}
		} else if strings.Contains(got, "command=") || scenario != "negative" && !strings.Contains(got, "error=") {
			t.Fatal(got)
		}
	}
}
func TestSpeechFailure(t *testing.T) {
	for _, code := range []int{401, 429, 500} {
		var n atomic.Int32
		srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { n.Add(1); w.WriteHeader(code) }))
		a := providers.Speech{Target: config.Target{URL: srv.URL, Service: config.Service{Protocol: "openai-transcription"}}}
		_, e := a.Transcribe(context.Background(), wav())
		srv.Close()
		if e == nil || n.Load() != 1 {
			t.Fatal("retry")
		}
	}
}

func TestLibraryTools(t *testing.T) {
	a, s := setup(t)
	for i, c := range []struct {
		ask, match string
		commands   int
	}{
		{"测试曲库查询", "op:play_match", 2},
		{"播放专辑小星星", "album:小星星", 1},
		{"不要放轻音乐", "没有执行操作", 0},
		{"放点轻音乐", "genre:轻音乐", 1},
		{"播放我喜欢的歌", "favorite:true", 1},
		{"有哪些儿歌", "op:search_library", 1},
	} {
		id := int64(10 + i)
		check(t, a.StartTurn(id))
		check(t, a.SubmitText(id, c.ask))
		r := collect(t, a, s, id)
		if !strings.Contains(r, c.match) || strings.Count(r, "command=") != c.commands {
			t.Error(c.ask, r)
		}
	}
}
