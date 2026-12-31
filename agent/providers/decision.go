package providers

import (
	"bud/mcp"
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
	policy := decision
	if tool.Info().Name == mcp.ControlName {
		policy = "仅判断本轮是否明确要求控制播放。只执行一个动作。区分拒绝操作和要求停止。引用、假设、咨询、复合请求、无关或不确定不调用。"
	}
	a := fantasy.NewAgent(model, fantasy.WithSystemPrompt(safety+policy),
		fantasy.WithTools(tool), fantasy.WithMaxRetries(0), fantasy.WithMaxOutputTokens(128), fantasy.WithStopConditions(fantasy.StepCountIs(1)))
	_, err = a.Stream(ctx, fantasy.AgentStreamCall{OnStepFinish: f.recordStep, Prompt: prompt})
	return err
}
