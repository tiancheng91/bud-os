package mobile

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"sync/atomic"
	"testing"
	"time"

	"bud/config"
)

type testUsage struct{ chars, turns, asrMillis, stories atomic.Int64 }

func (u *testUsage) OnUsage(k string, n, _, _ int64) {
	switch k {
	case "tts":
		u.chars.Add(n)
	case "turn":
		u.turns.Add(n)
	case "asr_ms":
		u.asrMillis.Add(n)
	case "story":
		u.stories.Add(n)
	}
}
func TestWakeKeepsVoiceAndSkipsHistory(t *testing.T) {
	dir := t.TempDir()
	var requests atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests.Add(1)
		var q struct {
			Text  string
			Voice string `json:"voice_id"`
		}
		if json.NewDecoder(r.Body).Decode(&q) != nil || q.Text != "我在。" || r.URL.Path != "/tts" {
			t.Error("sent non-wake content")
			w.WriteHeader(400)
			return
		}
		switch q.Voice {
		case "stella":
			w.Write([]byte{1, 0})
		case "tide":
			w.Write([]byte{2, 0})
		default:
			w.WriteHeader(503)
		}
	}))
	defer srv.Close()
	e, events := setup(t)
	usage := new(testUsage)
	check(t, e.SetUsageSink(usage))
	for i, x := range []struct {
		voice    string
		pcm      byte
		requests int32
	}{
		{"stella", 1, 1}, {"stella", 1, 1}, {"tide", 2, 2}, {"missing", 0, 3}, {"stella", 1, 3},
	} {
		id := int64(i + 1)
		e.mu.Lock()
		e.next.TTS = config.Target{Service: config.Service{Provider: "deepseek", Protocol: "deepseek-tts", Voice: x.voice}, URL: srv.URL + "/tts"}
		e.mu.Unlock()
		check(t, e.StartWake(id, dir))
		if e.SubmitText(id, "下一首") == nil || e.StartWake(id, dir) == nil {
			t.Fatal("wake allowed ordinary input or replay")
		}
		select {
		case ev := <-events.ch:
			if ev.Type != "wake_done" || ev.ID != id || requests.Load() != x.requests {
				t.Fatalf("unexpected event %+v calls=%d", ev, requests.Load())
			}
		case <-time.After(3 * time.Second):
			t.Fatal("wake stalled")
		}
		if x.pcm == 0 {
			if len(events.pcm) != 0 {
				t.Fatal("voice fallback")
			}
		} else if len(events.pcm) != 1 || !bytes.Equal(<-events.pcm, []byte{x.pcm, 0}) {
			t.Fatal("wrong audio")
		}
	}
	e.mu.Lock()
	_, h := e.window.Snapshot()
	if usage.chars.Load() != 10 || usage.turns.Load() != 0 {
		t.Error("cache or wake counted twice")
	}
	e.mu.Unlock()
	files, err := filepath.Glob(filepath.Join(dir, "*.pcm"))
	if len(h) != 0 || err != nil || len(files) != 2 {
		t.Fatal("unexpected history or cache", len(h), files)
	}
	for _, f := range files {
		info, err := os.Stat(f)
		if err != nil || info.Mode().Perm()&0077 != 0 {
			t.Fatal("insecure cache file")
		}
	}
}

func TestCancelWakeDoesNotEmit(t *testing.T) {
	entered := make(chan struct{})
	release := make(chan struct{})
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { close(entered); <-release; w.Write([]byte{3, 0}) }))
	defer srv.Close()
	defer close(release)
	e, events := setup(t)
	e.next.TTS = config.Target{Service: config.Service{Provider: "deepseek", Protocol: "deepseek-tts", Voice: "stella"}, URL: srv.URL}
	check(t, e.StartWake(1, t.TempDir()))
	select {
	case <-entered:
	case <-time.After(time.Second):
		t.Fatal("wake not running")
	}
	e.Cancel(1)
	select {
	case <-events.ch:
		t.Fatal("stale wake event")
	case <-events.pcm:
		t.Fatal("stale PCM")
	case <-time.After(30 * time.Millisecond):
	}
}

func TestReplyBank(t *testing.T) {
	var calls atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var q struct {
			Text  string
			Voice string `json:"voice_id"`
		}
		if json.NewDecoder(r.Body).Decode(&q) != nil || q.Voice != "stella" || q.Text == "" {
			t.Error("invalid request")
		}
		calls.Add(1)
		w.Write([]byte{1, 0, 2, 0})
	}))
	defer srv.Close()
	raw, err := os.ReadFile("../../config/deepseek.yaml")
	check(t, err)
	key := []byte("test-only")
	bank, err := OpenReplies(string(raw), key, t.TempDir(), true)
	check(t, err)
	bank.target.URL = srv.URL
	if !bytes.Equal(key, make([]byte, len(key))) || calls.Load() != 0 || bank.Cached(0) {
		t.Fatal("implicit request")
	}
	if _, err = bank.Prepare(-1); err == nil {
		t.Fatal("unknown index")
	}
	for pass := 0; pass < 2; pass++ {
		for i := int32(0); i < ReplyCount(); i++ {
			pcm, err := bank.Prepare(i)
			check(t, err)
			if !bank.Cached(i) || len(pcm) != 4 {
				t.Fatal(i)
			}
		}
		if calls.Load() != ReplyCount() {
			t.Fatal("unexpected requests", calls.Load())
		}
	}
	if ReplyText(0, true) != "在呀！" || ReplyText(playIndex, true) != "好呀！" {
		t.Fatal("tone")
	}
	bank.cheerful = false
	if bank.Cached(0) || !bank.Cached(emptyIndex) {
		t.Fatal("wrong key for tone")
	}
	bank.Close()
	if _, err = bank.Prepare(0); err == nil {
		t.Fatal("closed bank")
	}
}

func TestRotatingReplies(t *testing.T) {
	e, _ := setup(t)
	check(t, e.SetReplyStyle(true, true))
	var prevWake, prevPlay string
	for i := 0; i < 100; i++ {
		w, p := e.nextReply(true), e.nextReply(false)
		if w == prevWake || p == prevPlay || w != "在呀！" && w != "我在！" && w != "来了！" || p != "好呀！" && p != "好嘞！" {
			t.Fatal(w, p)
		}
		prevWake, prevPlay = w, p
	}
}

type reminderCounter int

func (c *reminderCounter) AppendAudio(pcm []byte) bool {
	if *c < 0 {
		return false
	}
	*c += reminderCounter(len(pcm))
	return true
}

func TestReminderAudio(t *testing.T) {
	var calls atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls.Add(1)
		var q struct {
			Text  string
			Voice string `json:"voice_id"`
		}
		if json.NewDecoder(r.Body).Decode(&q) != nil || q.Voice != "stella" || r.URL.Path != "/tts" {
			t.Error("unexpected synthesis request")
		}
		switch q.Text {
		case "该喝水啦。", "时间到啦。":
			w.Write([]byte{1, 0, 2, 0})
		case "时间到啦，超长。":
			w.Write(make([]byte, 48000*65))
		case "时间到啦，失败。":
			w.WriteHeader(503)
		default:
			t.Error("unexpected reminder text")
		}
	}))
	defer srv.Close()
	e, events := setup(t)
	e.next.TTS = config.Target{Service: config.Service{Provider: "deepseek", Protocol: "deepseek-tts", Voice: "stella"}, URL: srv.URL + "/tts"}
	var size reminderCounter
	if e.ReminderAudio("喝水", &size) == nil || calls.Load() != 0 {
		t.Fatal("disabled reminder sent")
	}
	check(t, e.SetSkills("baby", "reminder"))
	for note, n := range map[string]reminderCounter{"喝水": 4, "": 4, "超长": 48000 * 65} {
		size = 0
		check(t, e.ReminderAudio(note, &size))
		if size != n {
			t.Fatalf("truncated reminder %d/%d", size, n)
		}
	}
	size = -1
	if e.ReminderAudio("喝水", &size) == nil || e.ReminderAudio("失败", &size) == nil {
		t.Fatal("ignored cancellation or failed request")
	}
	if len(events.pcm) != 0 || len(events.ch) != 0 {
		t.Fatal("creation interrupted a conversation")
	}
}
