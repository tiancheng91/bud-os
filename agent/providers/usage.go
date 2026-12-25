package providers

import (
	"encoding/json"
	"unicode"

	"charm.land/fantasy"
	"charm.land/fantasy/providers/openai"
	sdk "github.com/charmbracelet/openai-go"
)

// Meter receives numbers only. Input tokens exclude cache hits.
type Meter func(kind string, units, cached, output int64)

func (m Meter) Count(kind string, n int64) {
	if m != nil && n > 0 {
		m(kind, n, 0, 0)
	}
}

func speechUnits(s string) int64 {
	var n int64
	for _, r := range s {
		n++
		if unicode.Is(unicode.Han, r) {
			n++
		}
	}
	return n
}

// DeepSeek can also report cache hits outside prompt_tokens_details.
func streamUsage(c sdk.ChatCompletionChunk, extra map[string]any, md fantasy.ProviderMetadata) (fantasy.Usage, fantasy.ProviderMetadata) {
	u, meta := openai.DefaultStreamUsageFunc(c, extra, md)
	if u.TotalTokens > 0 && u.CacheReadTokens == 0 {
		var fields struct {
			Hit int64 `json:"prompt_cache_hit_tokens"`
		}
		if json.Unmarshal([]byte(c.Usage.RawJSON()), &fields) == nil && fields.Hit > 0 && fields.Hit <= u.InputTokens {
			u.InputTokens -= fields.Hit
			u.CacheReadTokens = fields.Hit
		}
	}
	return u, meta
}

// Each model step has its own usage, including tool selection and summaries.
func (f Flash) recordStep(step fantasy.StepResult) error {
	if f.Meter != nil && f.Provider == "deepseek" {
		u := step.Usage
		if u.TotalTokens == 0 {
			f.Meter.Count("missing", 1)
		} else {
			f.Meter("llm", u.InputTokens, u.CacheReadTokens, u.OutputTokens+u.ReasoningTokens)
		}
	}
	return nil
}
