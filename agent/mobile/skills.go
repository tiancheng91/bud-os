package mobile

import (
	"bud/providers"
	"bud/skills"
	"context"
	"strings"
	"time"
	"unicode"
)

// SetSkills receives a coarse band, never a birthday. A live turn is immutable.
func (e *Engine) SetSkills(band, enabled string) error {
	p, ok := skills.New(band, enabled)
	if !ok {
		return invalid
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.last != 0 || e.closed || e.current != nil {
		return stale
	}
	e.profile = p
	return nil
}

// ReminderSink accepts PCM only while a task is active. Returning false aborts the stream.
type ReminderSink interface{ AppendAudio(pcm []byte) bool }

func (e *Engine) ReminderAudio(note string, sink ReminderSink) error {
	e.mu.Lock()
	target, meter := e.next.TTS, e.meter
	ok := !e.closed && e.profile.Enabled("reminder") && target.Provider == "deepseek"
	e.mu.Unlock()
	if !ok || sink == nil || strings.IndexFunc(note, unicode.IsControl) >= 0 {
		return invalid
	}
	line := "时间到啦。"
	switch note {
	case "":
	case "喝水", "刷牙", "洗手", "睡觉", "起床", "吃饭", "出门", "休息":
		line = "该" + note + "啦。"
	default:
		line = "时间到啦，" + note + "。"
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	return (providers.Speech{Target: target, Meter: meter}).StreamReminder(ctx, line, target.Voice, func(pcm []byte) error {
		if !sink.AppendAudio(pcm) {
			return invalid
		}
		return nil
	})
}
func (t *turn) utilityReply(line string) {
	for _, index := range []int32{savedIndex, cancelledIndex} {
		if line == ReplyText(index, false) {
			t.brief(ReplyText(index, t.cheerful))
			return
		}
	}
	t.emit("text", line)
	if t.plan.TTS.Provider == "mock" {
		return
	}
	// A failed spoken confirmation must never replay an already committed task.
	_ = (providers.Speech{Target: t.plan.TTS, Meter: t.meter}).Synthesize(t.ctx, line, t.plan.TTS.Voice, func(b []byte) error {
		if !t.active() {
			return stale
		}
		t.cb.OnPCM(t.id, b)
		return nil
	})
}
