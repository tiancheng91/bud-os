package dialog

import (
	"context"
	"fmt"
	"strings"
	"testing"
	"time"

	"bud/providers"
)

func pair(i int) providers.Exchange {
	return providers.Exchange{Question: fmt.Sprint(i), Answer: strings.Repeat("芽", 350)}
}

func TestBackgroundKeepsNewTurns(t *testing.T) {
	var w Window
	defer w.Reset()
	start := make(chan []providers.Exchange, 1)
	release := make(chan struct{})
	summarize := func(ctx context.Context, _ string, old []providers.Exchange) (string, error) {
		start <- old
		select {
		case <-release:
			return "在聊小兔子", nil
		case <-ctx.Done():
			return "", ctx.Err()
		}
	}
	for i := 1; i <= 6; i++ {
		w.Add(pair(i), summarize)
	}
	select {
	case batch := <-start:
		if len(batch) != 2 || batch[1] != pair(2) {
			t.Fatal("wrong cut")
		}
	case <-time.After(time.Second):
		t.Fatal("not scheduled")
	}
	w.Add(pair(7), summarize)
	summary, turns := w.Snapshot()
	if len(turns) != 7 || turns[0] != pair(1) || summary != "" {
		t.Fatal("modified before ready")
	}
	close(release)
	until := time.Now().Add(time.Second)
	for summary == "" && time.Now().Before(until) {
		summary, turns = w.Snapshot()
		time.Sleep(time.Millisecond)
	}
	if summary != "在聊小兔子" || len(turns) != 5 || turns[0] != pair(3) || turns[4] != pair(7) {
		t.Fatal("lost concurrent turns")
	}
	turns[0] = pair(99)
	if w.turns[0] != pair(3) {
		t.Fatal("mutable snapshot")
	}
}
func TestResetAndHardLimit(t *testing.T) {
	for _, reset := range []bool{true, false} {
		var w Window
		canceled := make(chan struct{})
		f := func(ctx context.Context, _ string, _ []providers.Exchange) (string, error) {
			<-ctx.Done()
			close(canceled)
			return "过期的摘要", nil
		}
		for i := 1; i <= 6; i++ {
			w.Add(pair(i), f)
		}
		if reset {
			w.Reset()
		} else {
			for i := 7; i <= 12; i++ {
				w.Add(pair(i), f)
			}
		}
		select {
		case <-canceled:
		case <-time.After(time.Second):
			t.Fatal("orphan job")
		}
		w.Add(pair(13), nil)
		s, h := w.Snapshot()
		if s != "" || len(h) > keep+1 || h[len(h)-1] != pair(13) || reset && len(h) != 1 {
			t.Fatal("old state leaked")
		}
		w.Reset()
	}
}
func TestFailedSummaryDoesNotRetryEveryTurn(t *testing.T) {
	var w Window
	defer w.Reset()
	f := func(ctx context.Context, _ string, _ []providers.Exchange) (string, error) {
		return "", context.DeadlineExceeded
	}
	for i := 1; i <= 6; i++ {
		w.Add(pair(i), f)
	}
	deadline := time.Now().Add(time.Second)
	for w.pending != nil && time.Now().Before(deadline) {
		w.Snapshot()
		time.Sleep(time.Millisecond)
	}
	w.Add(pair(7), f)
	if w.pending != nil || len(w.turns) != 7 {
		t.Fatal("retried immediately or lost history")
	}
}

func TestRecentBudget(t *testing.T) {
	var w Window
	w.AddRecent(pair(1))
	w.AddRecent(pair(2))
	if _, turns := w.Snapshot(); len(turns) != 1 || turns[0].Question != "2" {
		t.Fatal("old exchange survived the budget")
	}
	w.AddRecent(providers.Exchange{Question: "3", Answer: strings.Repeat("字", 600)})
	if summary, turns := w.Snapshot(); len(turns) != 0 || summary != "" || w.pending != nil {
		t.Fatal("oversized answer must not be partly replayed or summarized")
	}
}

func TestAutoRotationAndIdle(t *testing.T) {
	var w Window
	now := time.Now()
	for i := 1; i <= 56; i++ {
		w.AddAuto(providers.Exchange{Question: fmt.Sprint(i), Answer: "嗯"}, now)
		if i == 32 || i == 56 {
			if len(w.turns) != 8 || w.turns[0].Question != fmt.Sprint(i-7) {
				t.Fatalf("turn %d: wrong retained history", i)
			}
		}
	}
	w.ExpireIdle(now.Add(10*time.Minute - time.Second))
	if len(w.turns) != 8 {
		t.Fatal("expired too soon")
	}
	w.ExpireIdle(now.Add(10 * time.Minute))
	if len(w.turns) != 0 {
		t.Fatal("stale context")
	}
	for i := 1; i <= 12; i++ {
		w.AddAuto(pair(i), now)
	}
	if len(w.turns) != 8 || w.turns[0].Question != "5" {
		t.Fatal("long dialogue was not trimmed as whole exchanges")
	}
	w.AddAuto(providers.Exchange{Question: "长", Answer: strings.Repeat("芽", 4096)}, now)
	if len(w.turns) != 0 {
		t.Fatal("oversized exchange kept")
	}
}
