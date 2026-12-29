package chatwire

import (
	"context"
	"strings"
	"testing"

	"charm.land/fantasy"
)

func TestStreamDefersToolsUntilComplete(t *testing.T) {
	const chunks = `data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","type":"function","function":{"name":"play","arguments":"{"}}]}}]}
data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"}"}}]},"finish_reason":"tool_calls"}]}
data: {"choices":[],"usage":{"prompt_tokens":100,"prompt_cache_hit_tokens":80,"completion_tokens":5,"total_tokens":105}}
`
	const done = "data: [DONE]\n"
	for name, input := range map[string]string{
		"ok": chunks + done, "disconnect": chunks,
		"invalid":     strings.Replace(chunks, `"arguments":"}"`, `"arguments":"!"`, 1) + done,
		"wrongFinish": strings.Replace(chunks, `"finish_reason":"tool_calls"`, `"finish_reason":"stop"`, 1) + done,
		"cancel":      chunks + done,
	} {
		t.Run(name, func(t *testing.T) {
			ctx, cancel := context.WithCancel(context.Background())
			defer cancel()
			if name == "cancel" {
				cancel()
			}
			var parts []fantasy.StreamPart
			err := consume(ctx, strings.NewReader(input), func(p fantasy.StreamPart) bool { parts = append(parts, p); return true })
			if name != "ok" {
				if err == nil || len(parts) != 0 {
					t.Fatalf("unexpected action %v %v", parts, err)
				}
				return
			}
			if err != nil || len(parts) != 2 || parts[0].Type != fantasy.StreamPartTypeToolCall || parts[0].ToolCallName != "play" || parts[0].ToolCallInput != "{}" || parts[1].Usage.CacheReadTokens != 80 || parts[1].Usage.InputTokens != 20 {
				t.Fatalf("%v %v", parts, err)
			}
		})
	}
}
