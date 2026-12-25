// Package bridge contains only the input schema and the turn-bound executor.
package bridge

import (
	"bud/tools"
	"charm.land/fantasy"
	"context"
	"encoding/json"
	"strings"
)

type Execute = func(id string, a tools.Action) (string, error)

type Filter struct {
	Language    string `json:"language,omitempty"`
	ContentType string `json:"content_type,omitempty"`
	Vocal       string `json:"vocal,omitempty"`
	Tempo       string `json:"tempo,omitempty"`
	Scene       string `json:"scene,omitempty"`

	Favorite bool   `json:"favorite,omitempty"`
	Category string `json:"category,omitempty"`
	Title    string `json:"title,omitempty"`
	Album    string `json:"album,omitempty"`
	Artist   string `json:"artist,omitempty"`
	Genre    string `json:"genre,omitempty"`
}

func (q Filter) Action(op string) tools.Action {
	return tools.Action{Op: op, Language: q.Language, ContentType: q.ContentType, Vocal: q.Vocal, Tempo: q.Tempo, Scene: q.Scene, Favorite: q.Favorite, Category: q.Category, Title: q.Title, Album: q.Album, Artist: q.Artist, Genre: q.Genre}
}

// Reject extra fields (in particular a supplied op on the read-only tool)
// even when the provider ignores the declared schema.
func Run[T any](ctx context.Context, call fantasy.ToolCall, arg T, action tools.Action, exec Execute) (fantasy.ToolResponse, error) {
	d := json.NewDecoder(strings.NewReader(call.Input))
	d.DisallowUnknownFields()
	if ctx.Err() != nil || exec == nil || !action.Valid() || d.Decode(&arg) != nil {
		return fantasy.NewTextErrorResponse("拒绝"), nil
	}
	receipt, err := exec(call.ID, action)
	if err != nil {
		return fantasy.NewTextErrorResponse("未执行"), nil
	}
	return fantasy.NewTextResponse(receipt), nil
}
