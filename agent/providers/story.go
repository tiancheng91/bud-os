package providers

import (
	"context"

	"charm.land/fantasy"
)

// StreamStory is deliberately isolated from chat memory and device tools.
func (f Flash) StreamStory(ctx context.Context, topic string, delta func(string) error) error {
	model, err := f.languageModel(ctx)
	if err != nil {
		return err
	}
	a := fantasy.NewAgent(model,
		fantasy.WithMaxRetries(0),
		fantasy.WithMaxOutputTokens(480), fantasy.WithStopConditions(fantasy.StepCountIs(1)),
		fantasy.WithSystemPrompt(safety+stageHint(f.Stage)+"\n"+f.Profile.Story(f.Stage)),
	)
	_, err = a.Stream(ctx, fantasy.AgentStreamCall{OnStepFinish: f.recordStep, Prompt: topic, OnTextDelta: func(_ string, s string) error { return delta(s) }})
	return err
}

// Keep the stable persona first. Only the parent's chosen style varies by stage.
func stageHint(stage string) string {
	switch stage {
	case "speak":
		return "\n学说话：顺着孩子的词扩成短句，故事也轻重复关键词。不考试、不催跟读、不批评发音。"
	case "explore":
		return "\n侧重探索：顺着发现和问题举例讲因果，区分想象和事实。故事让主角观察、尝试、发现。"
	default:
		return "\n听声音：家长常代操作。生活场景有节奏，轻柔拟声，温暖重复，不要求回应。"
	}
}
