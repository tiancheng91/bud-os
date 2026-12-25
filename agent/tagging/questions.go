package tagging

import (
	_ "embed"
	"encoding/json"
	"strings"
)

//go:embed questions.json
var questionJSON string

type prompt struct{ Cue, Clip, Text string }

var prompts []prompt

func init() {
	if err := json.Unmarshal([]byte(questionJSON), &prompts); err != nil {
		panic(err)
	}
}

// Only local pre-rendered prompts can be returned. A model may choose a
// matching cue or abstain. Filenames and model prose never become speech.
func storyQuestion(title, proposed string) string {
	var match string
	var generic []string
	for _, p := range prompts {
		if p.Cue == "" {
			generic = append(generic, p.Text)
		} else if strings.Contains(title, p.Cue) {
			if p.Text == proposed {
				return p.Text
			}
			if match == "" {
				match = p.Text
			}
		}
	}
	if proposed == "" && match != "" {
		return match
	}
	for _, q := range generic {
		if proposed == q {
			return q
		}
	}
	var total uint32
	for _, r := range title {
		total += uint32(r)
	}
	return generic[int(total%uint32(len(generic)))]
}
