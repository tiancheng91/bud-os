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

func TestWakeKeepsVoiceAndSkipsHistory(t *testing.T) {
	dir := t.TempDir()
	var requests atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests.Add(1)
		var q struct {
			Text  string
			Voice string `json:"voice_id"`
		}
		if json.NewDecoder(r.Body).Decode(&q) != nil || q.Text != "嗯，我在呀！" || r.URL.Path != "/tts" {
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
