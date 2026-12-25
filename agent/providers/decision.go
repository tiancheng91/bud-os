package providers

import (
	"charm.land/fantasy"
	"context"
	_ "embed"
)

//go:embed safety.txt
var safety string

//go:embed decision.txt
var decision string

// Choose runs one isolated turn. A tool only stages a decision. Neither free
// text nor a partial/failed stream can dispatch a device command.
func (f Flash) Choose(ctx context.Context, prompt string, tool fantasy.AgentTool) error {
	model, err := f.languageModel(ctx)
	if err != nil {
		return err
	}
	a := fantasy.NewAgent(model, fantasy.WithSystemPrompt(safety+decision),
		fantasy.WithTools(tool), fantasy.WithMaxRetries(0), fantasy.WithProviderOptions(quickReply()), fantasy.WithMaxOutputTokens(128), fantasy.WithStopConditions(fantasy.StepCountIs(1)))
	_, err = a.Stream(ctx, fantasy.AgentStreamCall{OnStepFinish: f.recordStep, Prompt: prompt})
	return err
}
