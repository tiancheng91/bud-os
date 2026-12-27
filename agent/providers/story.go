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
		fantasy.WithMaxRetries(0), fantasy.WithProviderOptions(quickReply()),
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
		return "\n陪伴侧重学说话。顺着孩子的词扩成自然短句。听到“猫猫”，可说“小猫咪，喵喵叫，它在晒太阳呢”。轻轻重复关键词。不考试。不催跟读。不批评发音。故事里自然重复同一个词。"
	case "explore":
		return "\n陪伴侧重探索。接住孩子的发现与疑问。用具体例子讲清因果。分清想象和事实。故事里让主角观察、尝试、发现。"
	default:
		return "\n陪伴侧重听声音。家长常代孩子操作。控制请求要简洁。生活场景有节奏。拟声轻柔。重复温暖有趣。不要求回应。"
	}
}
