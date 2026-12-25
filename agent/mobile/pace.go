package mobile

import "strings"

// PlaybackGate waits on the audio worker, never the UI or text stream.
// Cancellation unblocks the worker and vetoes the next paid request.
type PlaybackGate interface{ AwaitPlayback(turnID int64) bool }

func (e *Engine) SetPlaybackGate(g PlaybackGate) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.closed || e.last != 0 || e.current != nil {
		return stale
	}
	e.gate = g
	return nil
}

func (t *turn) readyToSpeak(first bool) bool {
	if !first && t.gate != nil && !t.gate.AwaitPlayback(t.id) {
		return false
	}
	return t.active()
}

// Respond at the first natural break. Later, group very short sentences, but
// prefer a clause boundary over sending a long, expensive paragraph to TTS.
func speechBreak(r rune, first bool, n int) bool {
	switch {
	case strings.ContainsRune("。！？!?\n", r):
		return first || n >= 18
	case strings.ContainsRune("，,；;：—", r):
		return first && n >= 12 || n >= 24
	}
	return false
}
