package providers

import (
	"unicode"

	"charm.land/fantasy"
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
