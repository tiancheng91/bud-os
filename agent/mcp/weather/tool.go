// Package weather only handles the unavailable response. It never requests a
// location or invokes a network provider.
package weather

import (
	"bud/tools"
	"strings"
)

func Match(q string) bool {
	return strings.Contains(q, "天气") && !strings.Contains(q, "为什么") && !tools.PlaybackRequest(q)
}

const Unavailable = "我暂时查不到天气呢。"
