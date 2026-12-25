package mcp

import (
	"context"
	"sync"

	"bud/tools"
	"charm.land/fantasy"
)

type choose func(context.Context, string, fantasy.AgentTool) error

// decision only collects a candidate. A failed, cancelled or ambiguous model
// stream must never commit an action, even if a tool already returned success.
type decision struct {
	mu     sync.Mutex
	calls  int
	action tools.Action
	answer string
}

func (d *decision) stage(_ string, a tools.Action) (string, error) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.calls++
	d.action = a
	return "已选择", nil
}

func (d *decision) respond(s string) {
	d.mu.Lock()
	defer d.mu.Unlock()
	d.calls++
	d.answer = s
}

func (d *decision) resolve(ctx context.Context, q string, decide choose, tool fantasy.AgentTool) (tools.Action, string, error) {
	if err := ctx.Err(); err != nil {
		return tools.Action{}, "", err
	}
	if err := decide(ctx, q, tool); err != nil {
		return tools.Action{}, "", err
	}
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.calls != 1 || ctx.Err() != nil {
		return tools.Action{}, "", ctx.Err()
	}
	return d.action, d.answer, nil
}
