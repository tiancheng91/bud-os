package mobile

import (
	"fmt"
	"os"
	"strings"
	"testing"

	"bud/providers"
)

func TestConversationHistory(t *testing.T) {
	engine, events := setup(t)
	run := func(id int64, question string) string {
		t.Helper()
		check(t, engine.StartTurn(id))
		check(t, engine.SubmitText(id, question))
		return collect(t, engine, events, id)
	}
	history := func() []providers.Exchange {
		engine.mu.Lock()
		defer engine.mu.Unlock()
		_, turns := engine.window.Snapshot()
		return turns
	}
	for id := int64(1); id <= 7; id++ {
		if got := run(id, fmt.Sprintf("月亮为什么弯弯的？%d", id)); !strings.Contains(got, "done") {
			t.Fatal(got)
		}
	}
	if got := run(8, "你好芽芽，放儿歌"); !strings.Contains(got, "receipt=ok") {
		t.Fatal(got)
	}
	if got := run(9, "测试异常"); !strings.Contains(got, "error=") {
		t.Fatal(got)
	}
	kept := history()
	if len(kept) != 7 {
		t.Fatalf("got %d exchanges, want 7", len(kept))
	}
	for i, pair := range kept {
		if pair.Question != fmt.Sprintf("月亮为什么弯弯的？%d", i+1) || pair.Answer == "" {
			t.Fatalf("unexpected exchange at %d", i)
		}
	}
	raw, err := os.ReadFile("../../config/mock.yaml")
	check(t, err)
	check(t, engine.Configure(strings.Replace(string(raw), "revision: 1", "revision: 2", 1), "", "{}", false, false, false))
	if len(history()) != 0 {
		t.Fatal("history crossed a configuration change")
	}
	run(10, "月亮为什么弯弯的？")
	if len(history()) != 1 {
		t.Fatal("missing exchange after reconfiguration")
	}
	engine.Close()
	if len(history()) != 0 {
		t.Fatal("history retained after close")
	}
}

func TestAutoKeepsActualMessage(t *testing.T) {
	e, s := setup(t)
	check(t, e.SetContextMode("auto"))
	q := "月亮为什么会变弯"
	check(t, e.StartTurn(1))
	check(t, e.SubmitText(1, q))
	log := collect(t, e, s, 1)
	e.mu.Lock()
	defer e.mu.Unlock()
	_, turns := e.window.Snapshot()
	if !strings.Contains(log, "final="+q+";") || strings.Contains(log, "本轮示范方式") || len(turns) != 1 ||
		!strings.Contains(turns[0].Question, "十万个为什么") || !strings.HasSuffix(turns[0].Question, "本轮原话："+q) {
		t.Fatal("lost prompt or leaked hints to the parent event")
	}
}

func TestAndroidContextModes(t *testing.T) {
	for _, mode := range []string{"off", "short", "auto", "long"} {
		t.Run(mode, func(t *testing.T) {
			e, events := setup(t)
			defer e.Close()
			if e.SetContextMode("bad") == nil {
				t.Fatal("unknown mode accepted")
			}
			check(t, e.SetContextMode(mode))
			replayed := 0
			for i := int64(1); i <= 9; i++ {
				e.mu.Lock()
				summary, turns := e.window.Snapshot()
				e.mu.Unlock()
				if summary != "" || (mode == "short" && len(turns) > 2) {
					t.Fatal("invalid context")
				}
				for j, pair := range turns {
					if pair.Question != fmt.Sprintf("月亮在哪里%d", int(i)-len(turns)+j) {
						t.Fatal("unexpected order")
					}
				}
				replayed += len(turns)
				check(t, e.StartTurn(i))
				check(t, e.SubmitText(i, fmt.Sprintf("月亮在哪里%d", i)))
				if got := collect(t, e, events, i); !strings.Contains(got, "done") {
					t.Fatal(got)
				}
			}
			if replayed != map[string]int{"off": 0, "short": 15, "auto": 36, "long": 36}[mode] {
				t.Fatalf("replayed %d exchanges", replayed)
			}
			if e.SetContextMode("off") == nil {
				t.Fatal("live mode change accepted")
			}
		})
	}
}
