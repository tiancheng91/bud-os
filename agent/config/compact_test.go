//go:build bud_compact

package config

import (
	"os"
	"testing"
)

func TestAndroidProfile(t *testing.T) {
	raw, err := os.ReadFile(os.Getenv("BUD_PROFILE"))
	if err != nil {
		t.Fatal(err)
	}
	c, err := Parse(raw)
	if err != nil || c.DeepSeek.Key != "deepseek_home" || c.Chat.Provider != "deepseek" || c.ASR.Provider != "deepseek" || c.TTS.Provider != "deepseek" {
		t.Fatal("invalid Android profile", err)
	}
	if _, err = c.Resolve(Policy{}); err == nil {
		t.Fatal("missing consent")
	}
	if _, err = c.Resolve(Policy{Text: true, Audio: true, Secrets: map[string]string{c.DeepSeek.Key: "test"}}); err != nil {
		t.Fatal(err)
	}
	for _, suffix := range []string{`,"unknown":true}`, `,"Schema":1}`, `}{}`, `,"raw_key":"x"}`} {
		if _, err = Parse(append([]byte(string(raw[:len(raw)-1])), suffix...)); err == nil {
			t.Fatal("accepted invalid profile", suffix)
		}
	}
}
