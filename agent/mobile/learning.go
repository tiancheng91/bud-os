package mobile

import (
	"bud/providers"
	"bufio"
	"context"
	"path/filepath"
	"strings"
	"unicode"
	"unicode/utf8"
)

// StartLessonAudio speaks a single bundled teaching line. The Android lesson
// player supplies curated text only, never transcripts or arbitrary tool input.
func (e *Engine) StartLessonAudio(id int64, dir, text string) error {
	return e.lessonAudio(id, dir, text, false)
}

// StartCachedLessonAudio is a strict local lookup. A miss emits an error without
// opening a connection, even if the device comes back online during the turn.
func (e *Engine) StartCachedLessonAudio(id int64, dir, text string) error {
	return e.lessonAudio(id, dir, text, true)
}

func (e *Engine) lessonAudio(id int64, dir, text string, cacheOnly bool) error {
	if !filepath.IsAbs(dir) || strings.TrimSpace(text) == "" || !utf8.ValidString(text) ||
		utf8.RuneCountInString(text) > 96 || strings.IndexFunc(text, unicode.IsControl) >= 0 {
		return invalid
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.closed || id <= e.last {
		return stale
	}
	if e.next.TTS.Provider != "deepseek" || e.next.TTS.Protocol != "deepseek-tts" {
		return invalid
	}
	e.stop()
	ctx, cancel := context.WithTimeout(context.Background(), e.timeout)
	t := &turn{Engine: e, id: id, ctx: ctx, cancel: cancel, plan: e.next, sealed: true}
	e.last, e.current = id, t
	generation := lessons.generation.Load()
	go func() {
		defer e.Cancel(id)
		err := t.playLesson(dir, text, cacheOnly, generation)
		switch ctx.Err() {
		case context.Canceled:
			return
		case context.DeadlineExceeded:
			t.emit("error", "timeout")
		default:
			if err != nil {
				t.emit("error", "unavailable")
			} else {
				t.emit("done", nil)
			}
		}
	}()
	return nil
}

func (t *turn) playLesson(dir, text string, cacheOnly bool, generation uint64) error {
	voice := t.plan.TTS
	path := lessonPath(dir, voice, text)
	emit := func(pcm []byte) error {
		if !t.active() {
			return stale
		}
		t.cb.OnPCM(t.id, pcm)
		return t.ctx.Err()
	}
	for {
		if !t.active() {
			return stale
		}
		lessons.mu.Lock()
		clip := openLesson(path)
		if clip != nil {
			lessons.mu.Unlock()
			defer clip.Close()
			return replayLesson(clip, emit)
		}
		if cacheOnly {
			lessons.mu.Unlock()
			return invalid
		}
		if pending := lessons.pending[path]; pending != nil {
			lessons.mu.Unlock()
			select {
			case <-t.ctx.Done():
				return t.ctx.Err()
			case <-pending:
				continue
			}
		}
		// Deduplicate cold requests even from different engines. Never hold
		// the cache lock across a network request or AudioTrack callback.
		done := make(chan struct{})
		lessons.pending[path] = done
		lessons.mu.Unlock()
		defer func() {
			lessons.mu.Lock()
			delete(lessons.pending, path)
			close(done)
			lessons.mu.Unlock()
		}()
		writer := lessonWriter{path: path, generation: generation}
		defer writer.close()
		// bufio latches disk failures and limits memory to one block. A full
		// disk must not stop speech or trigger a second synthesis.
		buf := bufio.NewWriterSize(&writer, lessonChunk)
		_, _ = buf.Write([]byte{0, 0, 0, 0}) // length is filled after a clean EOF
		speech := providers.Speech{Target: voice, Meter: t.meter}
		err := speech.Synthesize(t.ctx, text, voice.Voice, func(pcm []byte) error {
			if err := emit(pcm); err != nil {
				return err
			}
			_, _ = buf.Write(pcm)
			return nil
		})
		if err == nil && t.active() && buf.Flush() == nil {
			writer.commit(t.ctx)
		}
		return err
	}
}
