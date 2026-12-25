package providers

import (
	"bud/config"
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestMeteredStory(t *testing.T) {
	for _, detail := range []string{`"prompt_cache_hit_tokens":12`, `"prompt_tokens_details":{"cached_tokens":12}`} {
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("Content-Type", "text/event-stream")
			fmt.Fprintf(w, `data: {"id":"s","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","content":"小鸭游呀游。"}}]}

data: {"id":"s","object":"chat.completion.chunk","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

data: {"id":"s","object":"chat.completion.chunk","choices":[],"usage":{"prompt_tokens":30,"completion_tokens":6,"total_tokens":36,%s}}

data: [DONE]

`, detail)
		}))
		var report string
		model := Flash{Target: config.Target{URL: server.URL, Service: config.Service{Provider: "deepseek", Model: "deepseek-flash"}}, Meter: func(k string, a, b, c int64) { report += fmt.Sprint(k, ":", a, b, c) }}
		err := model.StreamStory(context.Background(), "自动", func(string) error { return nil })
		server.Close()
		if err != nil || report != "llm:18 12 6" {
			t.Fatal(detail, report, err)
		}
	}
	if speechUnits("小鸭 A1。") != 8 {
		t.Fatal("billing character count")
	}
}
