package mobile

import (
	"bud/providers"
	"context"
	"strconv"
	"strings"
	"time"
)

// A percentage is a live Android receipt. Never use the short response cache.
func (t *turn) volumeReply(receipt string) {
	raw, ok := strings.CutPrefix(receipt, "volume:")
	pct, err := strconv.Atoi(raw)
	if !ok || err != nil || pct < 0 || pct > 100 || raw != strconv.Itoa(pct) || !t.active() {
		return
	}
	t.emit("brief", "已调到 "+raw+"%。")
	if pct == 0 || t.plan.TTS.Provider == "mock" {
		return
	}
	ctx, cancel := context.WithTimeout(t.ctx, 4*time.Second)
	defer cancel()
	// Spell out the unit rather than relying on speech normalization of '%'.
	_ = (providers.Speech{Target: t.plan.TTS, Meter: t.meter}).Synthesize(ctx, "已调到百分之"+raw+"。", t.plan.TTS.Voice, func(pcm []byte) error {
		if !t.active() {
			return stale
		}
		t.cb.OnPCM(t.id, pcm)
		return nil
	})
}
