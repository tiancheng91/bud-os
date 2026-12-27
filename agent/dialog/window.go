package dialog

import (
	"context"
	"strings"
	"time"
	"unicode/utf8"

	"bud/providers"
)

// State belongs to one Engine. The owner serializes Snapshot, Add and Reset.
// Only immutable copies go to the worker. It never acquires the engine lock.
type Window struct {
	turns      []providers.Exchange
	summary    string
	pending    *job
	retryAfter int
	lastAuto   time.Time
}

type Summarize func(context.Context, string, []providers.Exchange) (string, error)
type job struct {
	cut    int
	cancel context.CancelFunc
	ready  chan string
}

const (
	// Conversation text only. Keep room for system instructions, tools and output.
	trigger   = 2048
	hardLimit = 4096
	keep      = 4
	batchSize = 12
	maxTurns  = 64

	autoTurns  = 32
	autoKeep   = 8
	autoBudget = 4096
)

func (w *Window) Reset() {
	if w.pending != nil {
		w.pending.cancel()
	}
	*w = Window{}
}

func (w *Window) Snapshot() (string, []providers.Exchange) {
	w.collect()
	return w.summary, append([]providers.Exchange(nil), w.turns...)
}

func (w *Window) collect() {
	j := w.pending
	if j == nil {
		return
	}
	select {
	case s := <-j.ready:
		w.pending = nil
		if s == "" {
			w.retryAfter = len(w.turns) + 3
			return
		}
		// Turns completed while the summary was in flight must survive.
		w.summary = s
		w.turns = append([]providers.Exchange(nil), w.turns[j.cut:]...)
		w.retryAfter = 0
	default:
	}
}

// Conservative estimate for short Chinese dialogue. No tokenizer on the device.
func cost(v []providers.Exchange) int {
	total := 0
	for _, t := range v {
		total += 12 + utf8.RuneCountInString(t.Question) + utf8.RuneCountInString(t.Answer)
	}
	return total
}

func (w *Window) Add(pair providers.Exchange, summarize Summarize) {
	if pair.Question == "" || pair.Answer == "" {
		return
	}
	w.collect()
	w.turns = append(w.turns, pair)
	n := len(w.turns)
	units := cost(w.turns) + utf8.RuneCountInString(w.summary)
	if units > hardLimit || n > maxTurns {
		// A slow, disabled or failing summary must never stall the next request.
		// Drop an entire block rather than shifting the prefix on every turn.
		if w.pending != nil {
			w.pending.cancel()
			w.pending = nil
		}
		start := n
		used := 0
		for start > 0 && n-start < keep {
			size := cost(w.turns[start-1 : start])
			if used+size > trigger {
				break
			}
			start--
			used += size
		}
		w.turns = append([]providers.Exchange(nil), w.turns[start:]...)
		w.retryAfter = 0
		return
	}
	if summarize == nil || w.pending != nil || n < keep+2 || n < w.retryAfter || (n < keep+batchSize && units < trigger) {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 6*time.Second)
	j := &job{cut: n - keep, cancel: cancel, ready: make(chan string, 1)}
	w.pending = j
	prev := w.summary
	batch := append([]providers.Exchange(nil), w.turns[:j.cut]...)
	go func() {
		defer cancel()
		s, err := summarize(ctx, prev, batch)
		s = strings.TrimSpace(s)
		if err != nil || ctx.Err() != nil || !utf8.ValidString(s) || utf8.RuneCountInString(s) > 240 {
			s = ""
		}
		j.ready <- s
	}()
}

// AddRecent retains only complete, adjacent exchanges. No summarizer runs in
// this mode. Drop oversized exchanges instead of quoting incomplete answers.
func (w *Window) AddRecent(pair providers.Exchange) {
	if pair.Question == "" || pair.Answer == "" {
		return
	}
	old := w.turns
	w.Reset()
	w.turns = []providers.Exchange{pair}
	if cost(w.turns) > 512 {
		w.turns = nil
		return
	}
	if n := len(old); n > 0 && cost(old[n-1:])+cost(w.turns) <= 512 {
		w.turns = []providers.Exchange{old[n-1], pair}
	}
}

// Auto appends whole exchanges between rotations. The estimate is in runes
// plus framing, independent of the provider's reported token counts.
func (w *Window) AddAuto(pair providers.Exchange, now time.Time) {
	if pair.Question == "" || pair.Answer == "" {
		return
	}
	w.lastAuto = now
	w.turns = append(w.turns, pair)
	n := len(w.turns)
	if n < autoTurns && cost(w.turns) < autoBudget {
		return
	}
	start := n
	for start > 0 && n-start < autoKeep && cost(w.turns[start-1:]) < autoBudget {
		start--
	}
	w.turns = append([]providers.Exchange(nil), w.turns[start:]...)
}

// ExpireIdle runs before building the next request, without a wake-up timer.
func (w *Window) ExpireIdle(now time.Time) {
	if !w.lastAuto.IsZero() && (now.Before(w.lastAuto) || now.Sub(w.lastAuto) >= 10*time.Minute) {
		w.Reset()
	}
}
