package mobile

import (
	"context"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"time"

	"bud/config"
	"bud/providers"
)

const maxWakeBytes = 3 * 24000 * 2

// StartWake runs only the selected TTS. Do not submit a wake to the dialogue
// history, ASR, or tools. A failed or slow first synthesis just resumes listening.
func (e *Engine) StartWake(id int64, dir string) error {
	if !filepath.IsAbs(dir) {
		return invalid
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.closed || id <= e.last {
		return stale
	}
	e.stop()
	ctx, cancel := context.WithTimeout(context.Background(), 2500*time.Millisecond)
	t := &turn{Engine: e, id: id, ctx: ctx, cancel: cancel, plan: e.next, sealed: true}
	e.last, e.current = id, t
	go func() {
		defer t.Cancel(t.id)
		phrase := t.nextReply(true)
		if t.varied {
			t.emit("wake_reply", phrase)
		}
		if pcm := t.shortAudio(ctx, dir, phrase); len(pcm) > 0 && t.active() {
			t.cb.OnPCM(id, pcm)
		}
		t.emit("wake_done", nil)
	}()
	return nil
}

// StartVoiceTurn uses the app cache for a closed set of short replies.
// The PCM and the synthesized text never contain library or user content.
func (e *Engine) StartVoiceTurn(id int64, dir string) error {
	return e.StartMediaTurn(id, dir, false)
}

// StartMediaTurn allows a model-requested pause only while playback is active.
func (e *Engine) StartMediaTurn(id int64, dir string, canPause bool) error {
	return e.StartSpeechTurn(id, dir, canPause, false)
}

// StartSpeechTurn marks just the first utterance after a keyword or wake reply.
// This flag never carries over to subsequent or manually initiated questions.
func (e *Engine) StartSpeechTurn(id int64, dir string, canPause, fromWake bool) error {
	if !filepath.IsAbs(dir) {
		return invalid
	}
	return e.startTurn(id, dir, canPause, fromWake, false)
}

// StartButtonTurn enables D10 playback controls for both button and keyword input.
func (e *Engine) StartButtonTurn(id int64, dir string, canPause, fromWake bool) error {
	if !filepath.IsAbs(dir) {
		return invalid
	}
	return e.startTurn(id, dir, canPause, fromWake, true)
}

func (t *turn) replyToCommand(op, receipt string) {
	if (op == "volume" || op == "quieter" || op == "louder") && receipt != "denied" {
		t.volumeReply(receipt)
		return
	}
	var result struct {
		Status string `json:"status"`
	}
	if json.Unmarshal([]byte(receipt), &result) == nil && result.Status != "" {
		receipt = result.Status
	}
	var phrase string
	switch receipt {
	case "ready":
		if op == "play_category" || op == "play_match" || op == "recommend" {
			phrase = t.nextReply(false)
		}
	case "empty":
		phrase = ReplyText(emptyIndex, t.cheerful)
	case "ambiguous":
		phrase = ReplyText(ambiguousIndex, t.cheerful)
	case "failed":
		phrase = ReplyText(failedIndex, t.cheerful)
	case "denied":
		phrase = ReplyText(deniedIndex, t.cheerful)
	}
	t.brief(phrase)
}
func (t *turn) brief(phrase string) {
	if phrase == "" || !t.active() {
		return
	}
	t.emit("brief", phrase)
	if t.cacheDir == "" {
		return
	}
	// A slow or unavailable TTS must not prevent local playback.
	ctx, cancel := context.WithTimeout(t.ctx, 1200*time.Millisecond)
	defer cancel()
	if pcm := t.shortAudio(ctx, t.cacheDir, phrase); len(pcm) > 0 && ctx.Err() == nil && t.active() {
		t.cb.OnPCM(t.id, pcm)
	}
}

func (t *turn) shortAudio(ctx context.Context, dir, phrase string) []byte {
	return synthesizeReply(ctx, t.plan.TTS, dir, phrase, t.active, t.meter)
}
func replyPath(v config.Target, dir, phrase string) string {
	// Only app-private storage. Credentials and voice input are never persisted.
	key := sha256.Sum256([]byte(fmt.Sprintf("%s\x00%s\x00%s\x00%s\x00%s\x00%s", v.Provider, v.Protocol, v.URL, v.Model, v.Voice, phrase)))
	return filepath.Join(dir, fmt.Sprintf("wake-%x.pcm", key[:16]))
}
func readReply(path string) []byte {
	if f, err := os.Open(path); err == nil {
		b, err := io.ReadAll(io.LimitReader(f, maxWakeBytes+1))
		f.Close()
		if err == nil && len(b) > 0 && len(b) <= maxWakeBytes && len(b)%2 == 0 {
			return b
		}
	}
	return nil
}
func synthesizeReply(ctx context.Context, v config.Target, dir, phrase string, active func() bool, meter providers.Meter) []byte {
	if v.Provider == "mock" || ctx.Err() != nil || !active() {
		return nil
	}
	path := replyPath(v, dir, phrase)
	if pcm := readReply(path); pcm != nil {
		return pcm
	}
	var pcm []byte
	speech := providers.Speech{Target: v, Meter: meter}
	err := speech.Synthesize(ctx, phrase, v.Voice, func(chunk []byte) error {
		if len(pcm)+len(chunk) > maxWakeBytes || !active() {
			return invalid
		}
		pcm = append(pcm, chunk...)
		return nil
	})
	if err != nil || ctx.Err() != nil || len(pcm) == 0 || len(pcm)%2 != 0 || !active() {
		return nil
	}
	// Only commit a complete synthesis. A full cache must not suppress playback.
	if f, err := os.CreateTemp(dir, ".wake-*"); err == nil {
		defer os.Remove(f.Name())
		_, writeErr := f.Write(pcm)
		if f.Close() == nil && writeErr == nil && active() {
			_ = os.Rename(f.Name(), path)
		}
	}
	return pcm
}
