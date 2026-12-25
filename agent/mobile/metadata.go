package mobile

import (
	"bud/tagging"
	"encoding/json"
	"strings"
)

// ClassifyLocal is intentionally separate from the child's conversation.
// It accepts display fields only. A release build must obtain separate consent
// before invoking tagging.Suggest instead of this local model fixture.
func ClassifyLocal(batch string) (string, error) {
	var rows []tagging.Metadata
	if len(batch) > 32768 {
		return "", invalid
	}
	dec := json.NewDecoder(strings.NewReader(batch))
	dec.DisallowUnknownFields()
	if dec.Decode(&rows) != nil {
		return "", invalid
	}
	patches, err := tagging.Mock(rows)
	if err != nil {
		return "", err
	}
	b, err := json.Marshal(patches)
	return string(b), err
}
