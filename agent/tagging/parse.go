package tagging

import (
	"encoding/json"
	"strings"
	"unicode/utf8"
)

// Require the exact schema, including all fields for abstentions. Walk keys
// explicitly because normal struct decoding accepts duplicate and folded keys.
func decodeRow(raw json.RawMessage) (Suggestion, error) {
	var s Suggestion
	d := json.NewDecoder(strings.NewReader(string(raw)))
	d.UseNumber()
	start, err := d.Token()
	if err != nil || start != json.Delim('{') {
		return s, ErrOutput
	}
	seen := make(map[string]bool, 10)
	for d.More() {
		key, e := d.Token()
		k, ok := key.(string)
		if e != nil || !ok || seen[k] {
			return s, ErrOutput
		}
		seen[k] = true
		val, e := d.Token()
		if e != nil {
			return s, ErrOutput
		}
		switch k {
		case "index":
			n, ok := val.(json.Number)
			if !ok {
				return s, ErrOutput
			}
			index, e := n.Int64()
			if e != nil || index < 0 || index >= MaxBatch {
				return s, ErrOutput
			}
			s.Index = int(index)
		case "confidence":
			n, ok := val.(json.Number)
			if !ok {
				return s, ErrOutput
			}
			score, e := n.Float64()
			if e != nil || score < 0 || score > 1 {
				return s, ErrOutput
			}
			s.Confidence = score
		case "album", "artist", "genre", "question":
			text, ok := val.(string)
			if !ok || !valid(text) {
				return s, ErrOutput
			}
			switch k {
			case "question":
				s.Question = text
			case "album":
				s.Album = text
			case "artist":
				s.Artist = text
			case "genre":
				s.Genre = text
			}
		default:
			v, ok := val.(string)
			dest := s.field(k)
			if !ok || dest == nil || v != "" && !allowed(k, v) {
				return s, ErrOutput
			}
			*dest = v
		}
	}
	if !seen["index"] || !seen["album"] || !seen["artist"] || !seen["genre"] || !seen["confidence"] {
		return s, ErrOutput
	}
	return s, nil
}

// Never trust a confident model to attribute a recording. Require explicit
// role-labelled evidence in this row, even if a sibling track has both fields.
func supported(r Metadata, role, value string) bool {
	if value == "" {
		return false
	}
	for _, field := range []string{r.Title, r.Group} {
		for _, part := range strings.FieldsFunc(field, func(c rune) bool { return strings.ContainsRune("；;|｜", c) }) {
			if strings.TrimSpace(part) == role+"="+value {
				return true
			}
		}
	}
	return false
}

func parse(rows []Metadata, text string) ([]Suggestion, error) {
	var raw []json.RawMessage
	if len(text) > 32768 || !utf8.ValidString(text) || json.Unmarshal([]byte(text), &raw) != nil || len(raw) != len(rows) {
		return nil, ErrOutput
	}
	out := make([]Suggestion, 0, len(rows))
	for i, b := range raw {
		s, err := decodeRow(b)
		if err != nil || s.Index != i {
			return nil, ErrOutput
		}
		if s.Confidence < MinConfidence {
			continue
		}
		r := rows[i]
		if r.Album != "" || !supported(r, "专辑", s.Album) {
			s.Album = ""
		}
		if r.Artist != "" || !supported(r, "歌手", s.Artist) {
			s.Artist = ""
		}
		if r.Genre != "" {
			s.Genre = ""
		}
		if r.Story {
			s.Question = storyQuestion(r.Title, s.Question)
		} else {
			s.Question = ""
		}
		markers := evidence(r)
		for k := range choices {
			dst := s.field(k)
			if *dst != *markers.field(k) {
				*dst = ""
			}
		}
		if !s.empty() {
			out = append(out, s)
		}
	}
	return out, nil
}
