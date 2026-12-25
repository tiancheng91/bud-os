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

	"bud/providers"
)

const wakePhrase = "嗯，我在呀！"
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
		if pcm := t.shortAudio(ctx, dir, wakePhrase); len(pcm) > 0 && t.active() {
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
	if !filepath.IsAbs(dir) {
		return invalid
	}
	return e.startTurn(id, dir, canPause)
}

func (t *turn) replyToCommand(op, receipt string) {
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
			phrase = "好呀。"
		}
	case "empty":
		phrase = "没找到呢。"
	case "ambiguous":
		phrase = "有好几首呢。"
	case "failed":
		phrase = "这首放不了。"
	case "denied":
		phrase = "暂时调不了。"
	}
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
	v := t.plan.TTS
	if v.Provider == "mock" {
		return nil
	}
	// Only app-private storage. Credentials and voice input are never persisted.
	key := sha256.Sum256([]byte(fmt.Sprintf("%s\x00%s\x00%s\x00%s\x00%s\x00%s", v.Provider, v.Protocol, v.URL, v.Model, v.Voice, phrase)))
	path := filepath.Join(dir, fmt.Sprintf("wake-%x.pcm", key[:16]))
	if f, err := os.Open(path); err == nil {
		b, err := io.ReadAll(io.LimitReader(f, maxWakeBytes+1))
		f.Close()
		if err == nil && len(b) > 0 && len(b) <= maxWakeBytes && len(b)%2 == 0 {
			return b
		}
	}
	var pcm []byte
	speech := providers.Speech{Target: v}
	err := speech.Synthesize(ctx, phrase, v.Voice, func(chunk []byte) error {
		if len(pcm)+len(chunk) > maxWakeBytes || !t.active() {
			return invalid
		}
		pcm = append(pcm, chunk...)
		return nil
	})
	if err != nil || ctx.Err() != nil || len(pcm) == 0 || len(pcm)%2 != 0 || !t.active() {
		return nil
	}
	// Only commit a complete synthesis. A full cache must not suppress playback.
	if f, err := os.CreateTemp(dir, ".wake-*"); err == nil {
		defer os.Remove(f.Name())
		_, writeErr := f.Write(pcm)
		if f.Close() == nil && writeErr == nil && t.active() {
			_ = os.Rename(f.Name(), path)
		}
	}
	return pcm
}
