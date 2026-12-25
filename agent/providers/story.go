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
		fantasy.WithMaxOutputTokens(320), fantasy.WithStopConditions(fantasy.StepCountIs(1)),
		fantasy.WithSystemPrompt("你是温柔的芽芽，为五岁以下的小朋友讲一个原创中文小故事。只输出故事正文，讲大约一分钟，约一百五十到一百八十个字，短句为主，情节完整，自然收尾。开头马上出现主角，中间有轻轻的拟声词和一次温暖的小发现，最后一句安静收尾。用宝宝能听懂的词。不要标题、编号、符号装饰、提问、说教、危险动作、恐吓、暴力、广告、收集信息或要求孩子做任何事。"+stageHint(f.Stage)),
	)
	_, err = a.Stream(ctx, fantasy.AgentStreamCall{Prompt: topic, OnTextDelta: func(_ string, s string) error { return delta(s) }})
	return err
}

// Keep the stable persona first. Only the parent's chosen style varies by stage.
func stageHint(stage string) string {
	switch stage {
	case "speak":
		return "\n陪伴侧重学说话。顺着孩子说出的词扩成自然短句，比如听到“猫猫”，回应“小猫咪，喵喵叫，它在晒太阳呢”。轻轻重复关键词，不考试，不催跟读，不批评发音。故事里让同一个词自然出现几次。"
	case "explore":
		return "\n陪伴侧重探索。接着孩子的发现和疑问聊，讲明白为什么，用具体例子串起原因和结果，分清想象和事实。故事里让主角观察、尝试、发现。"
	default:
		return "\n陪伴侧重听声音。家长常会代孩子操作，控制请求保持简洁。聊天时用有节奏的生活场景、轻柔的拟声词和温暖的重复，让孩子听着也有趣，不要求回应。"
	}
}
