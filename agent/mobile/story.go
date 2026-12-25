package mobile

import (
	"bud/providers"
	"context"
	"strings"
	"time"
)

// StartStory accepts only a built-in topic. No microphone, history or player inputs.
func (e *Engine) StartStory(id int64, topic string) error {
	switch topic {
	case "月亮", "森林", "大海":
	default:
		return invalid
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if !e.profile.Enabled("storybook") || e.closed || id <= e.last || e.next.Chat.Provider != "deepseek" || e.next.TTS.Provider != "deepseek" {
		return invalid
	}
	e.stop()
	ctx, cancel := context.WithTimeout(context.Background(), 110*time.Second)
	t := &turn{Engine: e, id: id, ctx: ctx, cancel: cancel, plan: e.next, sealed: true}
	e.last, e.current = id, t
	go func() {
		defer t.Cancel(id)
		err := t.narrate(topic)
		switch t.ctx.Err() {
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

const maxParts = 16

// Drain the short model stream separately from slow, backpressured AudioTrack writes.
// Only complete sentences enter the bounded queue. Never queue a second PCM stream.
func (t *turn) narrate(topic string) error {
	ctx, cancel := context.WithCancel(t.ctx)
	defer cancel()
	lines := make(chan string, maxParts)
	finished := make(chan error, 1)
	go func() {
		defer close(lines)
		model := providers.Flash{Target: t.plan.Chat, Stage: t.stage, Profile: t.profile}
		var b strings.Builder
		parts, total, pending := 0, 0, 0
		flush := func() error {
			line := strings.TrimSpace(b.String())
			b.Reset()
			pending = 0
			if strings.Trim(line, "。！？!?") == "" {
				return nil
			}
			if parts == maxParts {
				return invalid
			}
			parts++
			lines <- line
			return nil
		}
		err := model.StreamStory(ctx, topic, func(s string) error {
			for _, r := range s {
				total++
				if total > 240 {
					return invalid
				}
				b.WriteRune(r)
				pending++
				// Send the first sentence immediately. Group later sentences to limit requests.
				if speechBreak(r, parts == 0, pending) {
					if err := flush(); err != nil {
						return err
					}
				}
			}
			return ctx.Err()
		})
		if err == nil {
			err = flush()
		}
		if parts == 0 && err == nil {
			err = invalid
		}
		finished <- err
	}()
	tts := providers.Speech{Target: t.plan.TTS}
	first := true
	for line := range lines {
		if !t.readyToSpeak(first) {
			return stale
		}
		first = false
		t.emit("story_line", line)
		err := tts.Synthesize(ctx, line, t.plan.TTS.Voice, func(pcm []byte) error {
			if !t.active() {
				return stale
			}
			t.cb.OnPCM(t.id, pcm)
			return nil
		})
		if err != nil {
			return err
		}
	}
	return <-finished
}
