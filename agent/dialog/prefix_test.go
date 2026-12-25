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

	"bud/config"
	"bud/providers"
)

// Compare the actual provider request, without claiming a server cache hit.
func TestAppendOnlyPrefix(t *testing.T) {
	requests := make(chan []json.RawMessage, 10)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var q struct {
			Messages []json.RawMessage
			Stream   bool
			Thinking struct{ Type string }
		}
		if err := json.NewDecoder(r.Body).Decode(&q); err != nil || !q.Stream || q.Thinking.Type != "disabled" {
			http.Error(w, "wrong mode", 400)
			return
		}
		requests <- q.Messages
		w.Header().Set("Content-Type", "text/event-stream")
		fmt.Fprint(w, "data: {\"id\":\"1\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"芽\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
	}))
	defer srv.Close()
	var window Window
	var last []json.RawMessage
	for i := 1; i <= 9; i++ {
		question := fmt.Sprintf("第%d问，月亮在哪里？", i)
		summary, history := window.Snapshot()
		model := providers.Flash{Target: config.Target{URL: srv.URL, Service: config.Service{Model: "deepseek-flash"}}, Summary: summary}
		var agent Agent = Local{Model: model, History: history}
		var answer strings.Builder
		err := agent.Stream(context.Background(), Request{SessionID: "test", TurnID: int64(i), Text: question}, func(s string) error { answer.WriteString(s); return nil })
		if err != nil || answer.String() != "芽" {
			t.Fatalf("turn %d: %v", i, err)
		}
		current := <-requests
		if len(current) == 0 || !bytes.Contains(current[0], []byte("你是芽芽")) || !bytes.Contains(current[0], []byte("不编造共同经历")) {
			t.Fatal("missing companion instructions in the stable prefix")
		}
		if len(current) != 2*i {
			t.Fatalf("turn %d has %d messages", i, len(current))
		}
		for j, m := range last {
			if !bytes.Equal(m, current[j]) {
				t.Fatalf("turn %d lost prefix at %d", i, j)
			}
		}
		last = current
		window.Add(providers.Exchange{Question: question, Answer: answer.String()}, model.Summarize)
	}
}
