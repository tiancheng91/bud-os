// Package tagging proposes missing catalog fields. It has no database, file,
// microphone or player access. The parent UI decides whether to apply a patch.
package tagging

import (
	"errors"
	"strings"
	"unicode"
	"unicode/utf8"
)

const (
	MaxBatch      = 12
	MinConfidence = 0.85
)

var (
	ErrInput       = errors.New("invalid metadata batch")
	ErrOutput      = errors.New("invalid tagging response")
	ErrConsent     = errors.New("parent metadata sharing authorization required")
	ErrUnavailable = errors.New("metadata provider unavailable")
)

// Metadata is the entire wire payload. Group is a single parent-approved
// display label, never a directory path, document ID or URI.
type Metadata struct {
	Story  bool   `json:"story,omitempty"`
	Title  string `json:"title"`
	Album  string `json:"album"`
	Artist string `json:"artist"`
	Genre  string `json:"genre"`
	Group  string `json:"group"`
}

// Index is relative to the current batch. Empty strings mean leave unchanged.
type Suggestion struct {
	Question    string  `json:"question,omitempty"`
	Index       int     `json:"index"`
	Album       string  `json:"album"`
	Artist      string  `json:"artist"`
	Genre       string  `json:"genre"`
	Confidence  float64 `json:"confidence"`
	Language    string  `json:"language,omitempty"`
	ContentType string  `json:"content_type,omitempty"`
	Vocal       string  `json:"vocal,omitempty"`
	Tempo       string  `json:"tempo,omitempty"`
	Scene       string  `json:"scene,omitempty"`
}

func valid(values ...string) bool {
	for _, s := range values {
		if !utf8.ValidString(s) || utf8.RuneCountInString(s) > 128 || strings.IndexFunc(s, unicode.IsControl) >= 0 ||
			strings.ContainsAny(s, "/\\:") || strings.Contains(strings.ToLower(s), "%2f") || strings.TrimSpace(s) != s {
			return false
		}
	}
	return true
}

func validate(rows []Metadata) error {
	if len(rows) == 0 || len(rows) > MaxBatch {
		return ErrInput
	}
	for _, r := range rows {
		if !valid(r.Title, r.Album, r.Artist, r.Genre, r.Group) {
			return ErrInput
		}
	}
	return nil
}

// Mock is an offline lexical fixture. It never opens a network connection and
// does not infer singers or album credits from genre names.
func Mock(rows []Metadata) ([]Suggestion, error) {
	if err := validate(rows); err != nil {
		return nil, err
	}
	out := make([]Suggestion, 0, len(rows))
	for i, r := range rows {
		s := evidence(r)
		if !s.empty() {
			s.Index = i
			s.Confidence = 1 // exact marker in the metadata, not a suitability score
			out = append(out, s)
		}
	}
	return out, nil
}
