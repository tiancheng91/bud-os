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
		return append([]providers.Exchange(nil), engine.history...)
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
	if len(kept) != 6 {
		t.Fatalf("got %d exchanges, want 6", len(kept))
	}
	for i, pair := range kept {
		if pair.Question != fmt.Sprintf("月亮为什么弯弯的？%d", i+2) || pair.Answer == "" {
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
