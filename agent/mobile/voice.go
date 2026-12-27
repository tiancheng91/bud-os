package mobile

import (
	"bud/config"
	"bud/tools"
	"encoding/json"
	"strings"
)

// OpenVoice is only called after explicit parental opt-in. Only the packaged
// DeepSeek profile is accepted. A missing key never changes provider.
func OpenVoice(raw string, deepseek []byte, stage string, cb Callback) (*Engine, error) {
	defer clear(deepseek)
	if stage != "listen" && stage != "speak" && stage != "explore" {
		return nil, invalid
	}

	cfg, err := config.Parse([]byte(raw))
	if err != nil || cfg.ASR.Provider != "deepseek" || cfg.Chat.Provider != "deepseek" ||
		cfg.TTS.Provider != "deepseek" {
		return nil, invalid
	}
	keys := map[string]string{cfg.DeepSeek.Key: string(deepseek)}
	plan, err := cfg.Resolve(config.Policy{Audio: true, Text: true, Secrets: keys})
	if err != nil || cb == nil {
		return nil, invalid
	}
	e := newEngine(cb)
	e.next = plan
	e.stage = stage
	e.contextMode = "auto"
	return e, nil
}

// LibraryCommand keeps typed song requests local even when voice is online.
func LibraryCommand(s string) (string, error) {
	s = strings.TrimSpace(s)
	if s == "" || len(s) > 256 {
		return "", invalid
	}
	a, blocked := tools.Rule(s)
	if !blocked && !a.Valid() {
		a, blocked = tools.Rule("播放" + s)
	}
	if blocked || !a.Valid() {
		return "", invalid
	}
	raw, err := json.Marshal(a)
	return string(raw), err
}
