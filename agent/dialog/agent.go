// Package dialog separates the text-only conversation from device permissions.
package dialog

import (
	"context"

	"bud/providers"
)

// Request contains only finalized text. No audio, credentials or device handles.
type Request struct {
	SessionID string
	TurnID    int64
	Text      string
}

// Agent delivers ordered text deltas until Stream returns. A canceled context
// or callback error ends the turn. Implementations must not call back afterwards.
type Agent interface {
	Stream(context.Context, Request, func(string) error) error
}

// Local binds the current turn's permissions and history only to the in-process
// agent. They are deliberately absent from the third-party interface.
type Local struct {
	Model   providers.LLM
	History []providers.Exchange
	Execute providers.Execute
}

func (a Local) Stream(ctx context.Context, r Request, emit func(string) error) error {
	return a.Model.Stream(ctx, a.History, r.Text, emit, a.Execute)
}
