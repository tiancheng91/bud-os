package tagging

import (
	"bud/config"
	"bud/internal/chatwire"
	"context"
	_ "embed"
	"encoding/json"
	"net/http"
	"strings"
	"time"

	"charm.land/fantasy"
)

//go:embed prompt.txt
var template string

var instruction = template + "\n" + questionJSON

// Suggest requires explicit consent for this batch, independently of ordinary
// chat permission. Resolve the target locally; never derive it from a model.
func Suggest(ctx context.Context, target config.Target, parentConsent bool, rows []Metadata) ([]Suggestion, error) {
	return suggest(ctx, target, parentConsent, rows, nil)
}

func suggest(ctx context.Context, target config.Target, consent bool, rows []Metadata, transport http.RoundTripper) ([]Suggestion, error) {
	if !consent {
		return nil, ErrConsent
	}
	if err := validate(rows); err != nil {
		return nil, err
	}
	if target.Provider != "deepseek" || target.Model != "deepseek-flash" || target.Thinking ||
		target.URL != "https://api.deepseek.com" || strings.TrimSpace(target.Token) == "" || strings.ContainsAny(target.Token, "\r\n") {
		return nil, ErrInput
	}
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	client := &http.Client{Transport: transport, Timeout: 20 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return ErrUnavailable }}
	model := chatwire.Model{BaseURL: target.URL, Token: target.Token, ID: target.Model, Client: client}
	body, err := json.Marshal(rows)
	if err != nil {
		return nil, ErrInput
	}
	// Single text-only call, no agent, tools, shared history or retries.
	limit := int64(3072)
	response, err := model.Generate(ctx, fantasy.Call{
		Prompt:          fantasy.Prompt{fantasy.NewSystemMessage(instruction), fantasy.NewUserMessage(string(body))},
		MaxOutputTokens: &limit,
	})
	if ctx.Err() != nil {
		return nil, ctx.Err()
	}
	if err != nil {
		return nil, ErrUnavailable
	}
	if response.FinishReason != fantasy.FinishReasonStop || len(response.Content) != 1 {
		return nil, ErrOutput
	}
	return parse(rows, response.Content.Text())
}
