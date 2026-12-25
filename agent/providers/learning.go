package providers

import (
	"charm.land/fantasy"
	"context"
	"errors"
	"strings"
)

const curriculum = `
你为五岁以下孩子安排一次轻松的亲子活动。根据年龄、时长和菜单选择主题顺序和玩法，动静交替，低龄侧重声音与儿歌，最后用安静的短故事收尾。内容不足时本机会循环，至少安排两步。
sounds 是拟声，babble 是咿呀叠音，vocabulary 是生活认知，speak 是短句，english 是英语，nursery 是本地儿歌，storybook 是短故事。
仅输出 JSON 二维字符串数组。每行首项为菜单中的组号，后面为该组内选中的技能 ID，按实际播放顺序排列。示例 [["1","sounds","vocabulary"],["0","nursery","storybook"]]。组号不可重复，组内技能不可重复。不要输出文案、工具调用或代码围栏。`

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
