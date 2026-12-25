package mobile

import (
	"bud/config"
	"bytes"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func lessonEngine(t *testing.T, url string) (*Engine, *sink) {
	e, s := setup(t)
	e.next.TTS = config.Target{Service: config.Service{Provider: "deepseek", Protocol: "deepseek-tts", Voice: "stella"}, URL: url, Token: "test"}
	return e, s
}

func lessonResult(t *testing.T, s *sink, id int64, kind string) {
	t.Helper()
	select {
	case ev := <-s.ch:
		if ev.ID != id || ev.Type != kind {
			t.Fatalf("wanted %d %s, got %+v", id, kind, ev)
		}
	case <-time.After(4 * time.Second):
		t.Fatal("missing lesson result")
	}
}

func TestLessonCacheAndOffline(t *testing.T) {
	dir := t.TempDir()
	var calls atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var req struct {
			Text  string
			Voice string `json:"voice_id"`
		}
		if json.NewDecoder(r.Body).Decode(&req) != nil || req.Voice == "" || req.Text != "小鸭" {
			t.Error(req)
		}
		w.Write([]byte{byte(calls.Add(1)), 0})
	}))
	defer srv.Close()
	e, s := lessonEngine(t, srv.URL)
	meter := new(testUsage)
	check(t, e.SetUsageSink(meter))
	for _, text := range []string{" ", "x\ny", strings.Repeat("鸭", 97)} {
		if e.StartLessonAudio(1, dir, text) == nil {
			t.Fatal("accepted invalid line")
		}
	}
	if e.StartLessonAudio(1, "relative", "小鸭") == nil || ClearLessonCache("") == nil {
		t.Fatal("invalid dir")
	}
	check(t, e.StartCachedLessonAudio(1, dir, "小鸭"))
	lessonResult(t, s, 1, "error")
	if calls.Load() != 0 {
		t.Fatal("cache-only tried network")
	}

	for i, v := range []struct {
		model, voice, token string
		want                int32
	}{
		{"a", "stella", "one", 1}, {"a", "stella", "two", 1}, {"a", "other", "two", 2}, {"b", "other", "two", 3},
	} {
		id := int64(i + 2)
		e.mu.Lock()
		e.next.TTS.Model = v.model
		e.next.TTS.Voice = v.voice
		e.next.TTS.Token = v.token
		e.mu.Unlock()
		check(t, e.StartLessonAudio(id, dir, "小鸭"))
		if e.SubmitText(id, "关机") == nil || e.StartLessonAudio(id, dir, "小鸭") == nil {
			t.Fatal("accepted ordinary input or same id")
		}
		lessonResult(t, s, id, "done")
		if calls.Load() != v.want || len(s.pcm) != 1 || !bytes.Equal(<-s.pcm, []byte{byte(v.want), 0}) {
			t.Fatal("wrong voice/call count")
		}
	}
	path := lessonPath(dir, e.next.TTS, "小鸭")
	info, err := os.Stat(path)
	check(t, err)
	if info.Mode().Perm()&0077 != 0 || LessonCacheBytes(dir) != 18 || meter.chars.Load() != 12 || meter.turns.Load() != 0 {
		t.Fatal("wrong permission, size or cost")
	}
	check(t, os.Truncate(path, 4))
	check(t, e.StartCachedLessonAudio(6, dir, "小鸭"))
	lessonResult(t, s, 6, "error")
	if calls.Load() != 3 || len(s.pcm) != 0 {
		t.Fatal("played incomplete file")
	}
	replies := filepath.Join(dir, "wake-example.pcm")
	check(t, os.WriteFile(replies, []byte{1, 0}, 0600))
	check(t, ClearLessonCache(dir))
	_, err = os.Stat(replies)
	check(t, err)
	if LessonCacheBytes(dir) != 0 {
		t.Fatal("clear failed")
	}
}

func TestLessonLRU(t *testing.T) {
	if lessonBudget != 100<<20 {
		t.Fatal("expected 100 MiB pool")
	}
	dir := t.TempDir()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.Write([]byte{3, 0}) }))
	defer srv.Close()
	e, s := lessonEngine(t, srv.URL)
	path := func(line string) string { return lessonPath(dir, e.next.TTS, line) }
	for i, line := range []string{"鸭", "猫"} {
		id := int64(i + 1)
		check(t, e.StartLessonAudio(id, dir, line))
		lessonResult(t, s, id, "done")
		old := time.Now().Add(time.Duration(i-3) * time.Hour)
		check(t, os.Chtimes(path(line), old, old))
	}
	check(t, e.StartCachedLessonAudio(3, dir, "鸭"))
	lessonResult(t, s, 3, "done")
	// A sparse fixture fills the pool exactly. The last played item must stay.
	f, err := os.Create(path("其余"))
	check(t, err)
	check(t, f.Truncate(lessonBudget-12))
	check(t, f.Close())
	check(t, e.StartLessonAudio(4, dir, "新"))
	lessonResult(t, s, 4, "done")
	if LessonCacheBytes(dir) != lessonBudget {
		t.Fatal("capacity")
	}
	if _, err := os.Stat(path("猫")); !os.IsNotExist(err) {
		t.Fatal("evicted wrong item")
	}
	check(t, e.StartCachedLessonAudio(5, dir, "鸭"))
	lessonResult(t, s, 5, "done")
}

func TestLessonSharedFill(t *testing.T) {
	dir := t.TempDir()
	var requests atomic.Int32
	started, release := make(chan struct{}), make(chan struct{})
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if requests.Add(1) == 1 {
			close(started)
		}
		<-release
		w.Write([]byte{4, 0})
	}))
	defer srv.Close()
	a, x := lessonEngine(t, srv.URL)
	b, y := lessonEngine(t, srv.URL)
	check(t, a.StartLessonAudio(1, dir, "小鸭"))
	select {
	case <-started:
	case <-time.After(4 * time.Second):
		close(release)
		t.Fatal("not started")
	}
	err := b.StartLessonAudio(1, dir, "小鸭")
	close(release)
	check(t, err)
	lessonResult(t, x, 1, "done")
	lessonResult(t, y, 1, "done")
	if requests.Load() != 1 || len(x.pcm) != 1 || len(y.pcm) != 1 {
		t.Fatal("duplicate TTS")
	}
}

func TestLessonCancelAndClear(t *testing.T) {
	for _, mode := range []string{"clear", "cancel", "close", "broken"} {
		t.Run(mode, func(t *testing.T) {
			dir := t.TempDir()
			release := make(chan struct{})
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				io.Copy(io.Discard, r.Body)
				w.Write([]byte{1, 0})
				w.(http.Flusher).Flush()
				select {
				case <-release:
					if mode == "broken" {
						w.Write([]byte{2})
					} else {
						w.Write([]byte{2, 0})
					}
				case <-r.Context().Done():
				}
			}))
			defer srv.Close()
			e, s := lessonEngine(t, srv.URL)
			check(t, e.StartLessonAudio(1, dir, "鸭"))
			select {
			case <-s.pcm:
			case <-time.After(4 * time.Second):
				close(release)
				t.Fatal("not streamed")
			}
			lessons.mu.Lock()
			finished := lessons.pending[lessonPath(dir, e.next.TTS, "鸭")]
			lessons.mu.Unlock()
			switch mode {
			case "clear":
				check(t, ClearLessonCache(dir))
			case "close":
				e.Close()
			case "cancel":
				e.Cancel(1)
			}
			close(release)
			select {
			case <-finished:
			case <-time.After(3 * time.Second):
				t.Fatal("worker not released")
			}
			switch mode {
			case "broken":
				lessonResult(t, s, 1, "error")
			case "clear":
				lessonResult(t, s, 1, "done")
			default:
				if len(s.pcm) != 0 || len(s.ch) != 0 {
					t.Fatal("late output")
				}
			}
			if LessonCacheBytes(dir) != 0 {
				t.Fatal("incomplete or cleared audio cached")
			}
		})
	}
}

func TestLessonLargeClipAndDiskFailure(t *testing.T) {
	pcm := make([]byte, lessonChunk*2+520)
	for i := range pcm {
		pcm[i] = byte(i / 4096)
	}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { w.Write(pcm) }))
	defer srv.Close()
	dir := t.TempDir()
	e, s := lessonEngine(t, srv.URL)
	s.pcm = make(chan []byte, 1024)
	check(t, e.StartLessonAudio(1, dir, "雨点"))
	lessonResult(t, s, 1, "done")
	if LessonCacheBytes(dir) != int64(len(pcm)+4) {
		t.Fatal("cache block boundary")
	}
	playback := func() {
		t.Helper()
		var all bytes.Buffer
		for len(s.pcm) > 0 {
			all.Write(<-s.pcm)
		}
		if !bytes.Equal(all.Bytes(), pcm) {
			t.Fatal("PCM did not round-trip")
		}
	}
	playback()
	check(t, e.StartCachedLessonAudio(2, dir, "雨点"))
	lessonResult(t, s, 2, "done")
	playback()
	// This path cannot be used as a directory even when tests run as root.
	unwritable := filepath.Join(dir, "file")
	check(t, os.WriteFile(unwritable, []byte("x"), 0600))
	check(t, e.StartLessonAudio(3, unwritable, "小兔"))
	lessonResult(t, s, 3, "done")
	playback()
}
