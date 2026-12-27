package providers

import (
	"charm.land/fantasy"
	"context"
	"errors"
	"strings"
)

const curriculum = `
给五岁以下孩子安排轻松的亲子活动。按年龄、时长和菜单选主题、顺序和玩法。
动静交替。低龄多用声音和儿歌。最后用安静的短故事收尾。
至少两步。内容不足，本机循环。
sounds 拟声。babble 咿呀叠音。vocabulary 生活认知。speak 短句。english 英语。nursery 本地儿歌。storybook 短故事。
只输出 JSON 二维字符串数组。每行先写菜单组号。再按播放顺序写该组技能 ID。
示例 [["1","sounds","vocabulary"],["0","nursery","storybook"]]。
组号不重复。组内技能不重复。不要文案、工具调用或代码围栏。`

// Arrange is isolated from conversation history, tools and audio generation.
func (f Flash) Arrange(ctx context.Context, menu string) (string, error) {
	model, err := f.languageModel(ctx)
	if err != nil {
		return "", err
	}
	agent := fantasy.NewAgent(model, fantasy.WithSystemPrompt(safety+curriculum),
		fantasy.WithMaxRetries(0), fantasy.WithProviderOptions(quickReply()), fantasy.WithMaxOutputTokens(256),
		fantasy.WithStopConditions(fantasy.StepCountIs(1)))
	var b strings.Builder
	_, err = agent.Stream(ctx, fantasy.AgentStreamCall{Prompt: menu, OnStepFinish: f.recordStep,
		OnTextDelta: func(_ string, s string) error {
			if b.Len()+len(s) > 2048 {
				return errors.New("plan too long")
			}
			b.WriteString(s)
			return ctx.Err()
		}})
	return b.String(), err
}
