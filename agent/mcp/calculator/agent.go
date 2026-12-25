package calculator

import (
	"charm.land/fantasy"
	"context"
	_ "embed"
)

type input struct {
	Expression string `json:"expression"`
}

//go:embed prompt.txt
var prompt string

func New(accept func(string)) fantasy.AgentTool {
	return fantasy.NewAgentTool(Name, prompt, func(ctx context.Context, in input, _ fantasy.ToolCall) (fantasy.ToolResponse, error) {
		if ctx.Err() != nil {
			return fantasy.NewTextErrorResponse("取消"), nil
		}
		line, ok := Answer(in.Expression)
		if !ok {
			return fantasy.NewTextErrorResponse("无效算式"), nil
		}
		accept(line)
		return fantasy.NewTextResponse("已选择"), nil
	})
}
