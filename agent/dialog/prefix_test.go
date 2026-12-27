package dialog

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"bud/config"
	"bud/providers"
)

// Compare the actual provider request, without claiming a server cache hit.
func TestAppendOnlyPrefix(t *testing.T) {
	t.Run("auto", func(t *testing.T) { verifyPrefix(t, true) })
	t.Run("long", func(t *testing.T) { verifyPrefix(t, false) })
}

func verifyPrefix(t *testing.T, auto bool) {
	type request struct {
		Messages []json.RawMessage
		Tools    json.RawMessage
		Stream   bool
		Thinking struct{ Type string }
	}
	requests := make(chan request, 10)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var q request
		if err := json.NewDecoder(r.Body).Decode(&q); err != nil || !q.Stream || q.Thinking.Type != "disabled" {
			http.Error(w, "wrong mode", 400)
			return
		}
		requests <- q
		w.Header().Set("Content-Type", "text/event-stream")
		fmt.Fprint(w, "data: {\"id\":\"1\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"芽\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
	}))
	defer srv.Close()
	var window Window
	var last []json.RawMessage
	defer window.Reset()
	var tools, system json.RawMessage
	rounds := 28
	if auto {
		rounds = 57
	}
	for i := 1; i <= rounds; i++ {
		question := fmt.Sprintf("第%d问，月亮在哪里？", i)
		if auto {
			switch i % 8 {
			case 1:
				question = "月亮为什么会变弯？"
			case 3:
				question = "用英文怎么说月亮？"
			case 5:
				question = "音量怎么调？"
			case 7:
				question = "教我说月亮"
			}
		}
		summary, history := window.Snapshot()
		model := providers.Flash{Target: config.Target{URL: srv.URL, Service: config.Service{Model: "deepseek-flash"}}, Summary: summary}
		var agent Agent = Local{Model: model, History: history}
		var answer strings.Builder
		err := agent.Stream(context.Background(), Request{SessionID: "test", TurnID: int64(i), Text: question}, func(s string) error { answer.WriteString(s); return nil })
		if err != nil || answer.String() != "芽" {
			t.Fatalf("turn %d: %v", i, err)
		}
		req := <-requests
		current := req.Messages
		if len(current) == 0 || !bytes.Contains(current[0], []byte("你是芽芽")) || !bytes.Contains(current[0], []byte("不编造共同经历")) {
			t.Fatal("missing companion instructions in the stable prefix")
		}
		if i == 1 {
			tools, system = req.Tools, current[0]
		}
		if len(tools) == 0 || !bytes.Equal(req.Tools, tools) || !bytes.Equal(system, current[0]) {
			t.Fatalf("turn %d: changed tool or system prefix", i)
		}
		expected := 2 * i
		if auto && i > 32 {
			expected = 2 * (9 + (i-33)%24)
		} else if !auto && i > 16 {
			expected = 2*(i-12) + 1
		}
		if len(current) != expected {
			t.Fatalf("turn %d has %d messages", i, len(current))
		}
		for j, m := range last {
			if !bytes.Equal(m, current[j]) {
				t.Fatalf("turn %d lost prefix at %d", i, j)
			}
		}
		last = current
		pair := providers.Exchange{Question: question, Answer: answer.String()}
		if auto {
			pair.Question = model.UserMessage(question)
			window.AddAuto(pair, time.Now())
			if window.pending != nil || summary != "" {
				t.Fatal("unexpected auto summary")
			}
			if i >= 32 && (i-32)%24 == 0 {
				last = nil
			}
			continue
		}
		window.Add(pair, model.Summarize)
		if i != 16 && i != 28 {
			if window.pending != nil {
				t.Fatalf("unexpected summary at %d", i)
			}
			continue
		}
		if window.pending == nil || window.pending.cut != 12 {
			t.Fatalf("missing summary at %d", i)
		}
		select {
		case req := <-requests:
			if len(req.Tools) > 0 {
				t.Fatal("summary received tools")
			}
		case <-time.After(time.Second):
			t.Fatal("background summary did not start")
		}
		deadline := time.Now().Add(time.Second)
		for window.pending != nil && time.Now().Before(deadline) {
			summary, history = window.Snapshot()
			time.Sleep(time.Millisecond)
		}
		if summary != "芽" || len(history) != 4 || history[0].Question != fmt.Sprintf("第%d问，月亮在哪里？", i-3) {
			t.Fatalf("incorrect summary at %d, kept %d turns", i, len(history))
		}
		last = nil
	}
}
