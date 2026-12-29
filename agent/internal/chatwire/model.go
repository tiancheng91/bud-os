// Package chatwire implements the limited chat-completions surface used by BudOS.
// Fantasy retains ownership of tool authorization, execution and turn limits.
package chatwire

import (
	"bufio"
	"bytes"
	"charm.land/fantasy"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strings"
)

type Model struct {
	BaseURL, Token, ID string
	Client             *http.Client
}

func (m Model) Provider() string { return "openaicompat" }
func (m Model) Model() string    { return m.ID }

var unsupported = errors.New("unsupported chat operation")
var malformed = errors.New("invalid chat response")

func (Model) GenerateObject(context.Context, fantasy.ObjectCall) (*fantasy.ObjectResponse, error) {
	return nil, unsupported
}
func (Model) StreamObject(context.Context, fantasy.ObjectCall) (fantasy.ObjectStreamResponse, error) {
	return nil, unsupported
}

type object = map[string]any

func messages(prompt fantasy.Prompt) ([]object, error) {
	var out []object
	for _, msg := range prompt {
		var text strings.Builder
		var calls []object
		for _, part := range msg.Content {
			switch v := part.(type) {
			case fantasy.TextPart:
				text.WriteString(v.Text)
			case fantasy.ToolCallPart:
				calls = append(calls, object{"id": v.ToolCallID, "type": "function", "function": object{"name": v.ToolName, "arguments": v.Input}})
			case fantasy.ToolResultPart:
				var value string
				switch x := v.Output.(type) {
				case fantasy.ToolResultOutputContentText:
					value = x.Text
				case fantasy.ToolResultOutputContentError:
					value = x.Error.Error()
				default:
					return nil, unsupported
				}
				out = append(out, object{"role": "tool", "tool_call_id": v.ToolCallID, "content": value})
			default:
				return nil, unsupported
			}
		}
		if msg.Role == fantasy.MessageRoleTool {
			continue
		}
		row := object{"role": msg.Role, "content": text.String()}
		if len(calls) > 0 {
			row["tool_calls"] = calls
		}
		out = append(out, row)
	}
	return out, nil
}
func (m Model) request(ctx context.Context, c fantasy.Call, stream bool) (io.ReadCloser, error) {
	msgs, err := messages(c.Prompt)
	if err != nil {
		return nil, err
	}
	body := object{"messages": msgs, "model": m.ID, "thinking": object{"type": "disabled"}, "stream": stream}
	if stream {
		body["stream_options"] = object{"include_usage": true}
	}
	if c.MaxOutputTokens != nil {
		body["max_tokens"] = *c.MaxOutputTokens
	}
	if c.Temperature != nil {
		body["temperature"] = *c.Temperature
	}
	if len(c.Tools) > 0 {
		var tools []object
		for _, t := range c.Tools {
			f, ok := t.(fantasy.FunctionTool)
			if !ok {
				return nil, unsupported
			}
			tools = append(tools, object{"type": "function", "function": object{"name": f.Name, "description": f.Description, "parameters": f.InputSchema}})
		}
		body["tools"] = tools
	}
	if c.ToolChoice != nil {
		switch v := *c.ToolChoice; v {
		case fantasy.ToolChoiceAuto, fantasy.ToolChoiceNone, fantasy.ToolChoiceRequired:
			body["tool_choice"] = v
		default:
			body["tool_choice"] = object{"type": "function", "function": object{"name": v}}
		}
	}
	b, err := json.Marshal(body)
	if err != nil {
		return nil, err
	}
	req, err := http.NewRequestWithContext(ctx, "POST", strings.TrimRight(m.BaseURL, "/")+"/chat/completions", bytes.NewReader(b))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	if stream {
		req.Header.Set("Accept", "text/event-stream")
	}
	if m.Token != "" {
		req.Header.Set("Authorization", "Bearer "+m.Token)
	}
	res, err := m.Client.Do(req)
	if err != nil {
		return nil, err
	}
	if res.StatusCode != 200 {
		res.Body.Close()
		return nil, fmt.Errorf("chat HTTP %d", res.StatusCode)
	}
	return res.Body, nil
}

type usage struct {
	Input   int64 `json:"prompt_tokens"`
	Output  int64 `json:"completion_tokens"`
	Total   int64 `json:"total_tokens"`
	Hit     int64 `json:"prompt_cache_hit_tokens"`
	Details struct {
		Cached int64 `json:"cached_tokens"`
	} `json:"prompt_tokens_details"`
}

func (u usage) value() fantasy.Usage {
	hit := u.Details.Cached
	if hit == 0 {
		hit = u.Hit
	}
	if hit < 0 || hit > u.Input {
		hit = 0
	}
	return fantasy.Usage{InputTokens: u.Input - hit, CacheReadTokens: hit, OutputTokens: u.Output, TotalTokens: u.Total}
}

type toolDelta struct {
	Index    int
	ID, Type string
	Function struct{ Name, Arguments string }
}
type payload struct {
	Content string
	Calls   []toolDelta `json:"tool_calls"`
}
type response struct {
	Error   *json.RawMessage
	Usage   *usage
	Choices []struct {
		Index          int
		Message, Delta payload
		Finish         string `json:"finish_reason"`
	}
}

func (m Model) Generate(ctx context.Context, c fantasy.Call) (*fantasy.Response, error) {
	body, err := m.request(ctx, c, false)
	if err != nil {
		return nil, err
	}
	defer body.Close()
	b, err := io.ReadAll(io.LimitReader(body, 1<<20))
	if err != nil {
		return nil, err
	}
	var r response
	if json.Unmarshal(b, &r) != nil || r.Error != nil || len(r.Choices) != 1 || len(r.Choices[0].Message.Calls) > 0 {
		return nil, malformed
	}
	a := r.Choices[0]
	out := &fantasy.Response{FinishReason: fantasy.FinishReason(a.Finish), Content: fantasy.ResponseContent{fantasy.TextContent{Text: a.Message.Content}}}
	if r.Usage != nil {
		out.Usage = r.Usage.value()
	}
	return out, nil
}
func (m Model) Stream(ctx context.Context, c fantasy.Call) (fantasy.StreamResponse, error) {
	body, err := m.request(ctx, c, true)
	if err != nil {
		return nil, err
	}
	return func(yield func(fantasy.StreamPart) bool) {
		defer body.Close()
		if err := consume(ctx, body, yield); err != nil {
			yield(fantasy.StreamPart{Type: fantasy.StreamPartTypeError, Error: err})
		}
	}, nil
}
func consume(ctx context.Context, body io.Reader, emit func(fantasy.StreamPart) bool) error {
	s := bufio.NewScanner(io.LimitReader(body, 2<<20))
	s.Buffer(make([]byte, 4096), 256<<10)
	var calls []toolDelta
	var finish string
	var u fantasy.Usage
	var text, done bool
	for s.Scan() {
		if err := ctx.Err(); err != nil {
			return err
		}
		line := strings.TrimSpace(s.Text())
		if line == "" || strings.HasPrefix(line, ":") {
			continue
		}
		if !strings.HasPrefix(line, "data:") {
			continue
		}
		data := strings.TrimSpace(line[5:])
		if data == "[DONE]" {
			done = true
			break
		}
		var r response
		if json.Unmarshal([]byte(data), &r) != nil || r.Error != nil {
			return malformed
		}
		if r.Usage != nil {
			u = r.Usage.value()
		}
		if len(r.Choices) == 0 {
			continue
		}
		if len(r.Choices) != 1 || r.Choices[0].Index != 0 || finish != "" {
			return malformed
		}
		a := r.Choices[0]
		finish = a.Finish
		if a.Delta.Content != "" {
			if !text && !emit(fantasy.StreamPart{Type: fantasy.StreamPartTypeTextStart, ID: "0"}) {
				return nil
			}
			text = true
			if !emit(fantasy.StreamPart{Type: fantasy.StreamPartTypeTextDelta, ID: "0", Delta: a.Delta.Content}) {
				return nil
			}
		}
		for _, d := range a.Delta.Calls {
			if d.Index < 0 || d.Index > len(calls) || d.Index >= 16 || d.Type != "" && d.Type != "function" {
				return malformed
			}
			if d.Index == len(calls) {
				calls = append(calls, toolDelta{})
			}
			p := &calls[d.Index]
			if d.ID != "" {
				if p.ID != "" && p.ID != d.ID {
					return malformed
				}
				p.ID = d.ID
			}
			p.Function.Name += d.Function.Name
			p.Function.Arguments += d.Function.Arguments
			if len(p.Function.Name) > 128 || len(p.Function.Arguments) > 65536 {
				return malformed
			}
		}
	}
	if err := s.Err(); err != nil {
		return err
	}
	if err := ctx.Err(); err != nil {
		return err
	}
	if !done || finish == "" {
		return io.ErrUnexpectedEOF
	}
	reason := fantasy.FinishReasonStop
	if finish == "tool_calls" && len(calls) > 0 {
		reason = fantasy.FinishReasonToolCalls
	} else if finish != "stop" || len(calls) > 0 {
		return malformed
	}
	// Validate the entire sequence before exposing any action to Fantasy.
	seen := map[string]bool{}
	for _, p := range calls {
		args := strings.TrimSpace(p.Function.Arguments)
		if p.ID == "" || seen[p.ID] || p.Function.Name == "" || !strings.HasPrefix(args, "{") || !json.Valid([]byte(args)) {
			return malformed
		}
		seen[p.ID] = true
	}
	if text && !emit(fantasy.StreamPart{Type: fantasy.StreamPartTypeTextEnd, ID: "0"}) {
		return nil
	}
	for _, p := range calls {
		if !emit(fantasy.StreamPart{Type: fantasy.StreamPartTypeToolCall, ID: p.ID, ToolCallName: p.Function.Name, ToolCallInput: p.Function.Arguments}) {
			return nil
		}
	}
	emit(fantasy.StreamPart{Type: fantasy.StreamPartTypeFinish, FinishReason: reason, Usage: u})
	return nil
}
