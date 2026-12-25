package mobile

import (
	"bud/config"
	"bud/tools"
	"encoding/json"
	"strings"
)

// OpenVoice is only called after explicit parental opt-in. Only packaged
// service profiles are accepted. A missing key never changes provider.
func OpenVoice(raw string, deepseek, minimax []byte, cb Callback) (*Engine, error) {
	defer clear(deepseek)
	defer clear(minimax)
	cfg, err := config.Parse([]byte(raw))
	if err != nil || cfg.ASR.Provider != "deepseek" || cfg.Chat.Provider != "deepseek" ||
		(cfg.TTS.Provider != "deepseek" && cfg.TTS.Provider != "minimax") {
		return nil, invalid
	}
	keys := map[string]string{cfg.DeepSeek.Key: string(deepseek)}
	if cfg.TTS.Provider == "minimax" {
		keys[cfg.MiniMax.Key] = string(minimax)
	}
	plan, err := cfg.Resolve(config.Policy{Audio: true, Text: true, Secrets: keys})
	if err != nil || cb == nil {
		return nil, invalid
	}
	e := newEngine(cb)
	e.next = plan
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
