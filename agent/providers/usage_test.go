package providers

import (
	"bud/config"
	"context"
	"encoding/binary"
	"fmt"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestMeteredStory(t *testing.T) {
	for _, detail := range []string{`"prompt_cache_hit_tokens":12`, `"prompt_tokens_details":{"cached_tokens":12}`} {
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("Content-Type", "text/event-stream")
			fmt.Fprintf(w, `data: {"id":"s","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"role":"assistant","content":"小鸭游呀游。"}}]}

data: {"id":"s","object":"chat.completion.chunk","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

data: {"id":"s","object":"chat.completion.chunk","choices":[],"usage":{"prompt_tokens":30,"completion_tokens":6,"total_tokens":36,%s}}

data: [DONE]

`, detail)
		}))
		var report string
		model := Flash{Target: config.Target{URL: server.URL, Service: config.Service{Provider: "deepseek", Model: "deepseek-flash"}}, Meter: func(k string, a, b, c int64) { report += fmt.Sprint(k, ":", a, b, c) }}
		err := model.StreamStory(context.Background(), "自动", func(string) error { return nil })
		server.Close()
		if err != nil || report != "llm:18 12 6" {
			t.Fatal(detail, report, err)
		}
	}
	if speechUnits("小鸭 A1。") != 8 {
		t.Fatal("billing character count")
	}
}

func TestASRDuration(t *testing.T) {
	// 1.24 s of PCM, excluding the WAV header.
	wav := make([]byte, 44+1240*32)
	copy(wav, "RIFF")
	copy(wav[8:], "WAVEfmt ")
	copy(wav[36:], "data")
	for i, v := range map[int]uint32{4: uint32(len(wav) - 8), 16: 16, 20: 65537, 24: 16000, 28: 32000, 32: 1048578, 40: uint32(len(wav) - 44)} {
		binary.LittleEndian.PutUint32(wav[i:], v)
	}
	for _, tc := range []struct {
		name, body string
		status     int
		want       int64
	}{
		{"reported", `{"text":"儿歌","duration_ms":1234}`, 200, 1234},
		{"empty result", `{"text":"","duration_ms":600}`, 200, 600},
		{"fallback", `{"text":"儿歌"}`, 200, 1240},
		{"invalid duration", `{"text":"儿歌","duration_ms":15001}`, 200, 1240},
		{"failed", `{"duration_ms":1234}`, 503, 0},
		{"bad json", `{`, 200, 0},
		{"cancelled", `{"duration_ms":1234}`, 200, 0},
	} {
		t.Run(tc.name, func(t *testing.T) {
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				w.WriteHeader(tc.status)
				fmt.Fprint(w, tc.body)
			}))
			defer srv.Close()
			var got int64
			sp := Speech{Target: config.Target{URL: srv.URL, Service: config.Service{Protocol: "deepseek-asr"}}, Meter: func(k string, n, c, o int64) {
				if k != "asr_ms" || got != 0 || c != 0 || o != 0 {
					t.Fatal("unexpected usage", k, n, c, o)
				}
				got = n
			}}
			ctx, cancel := context.WithCancel(context.Background())
			defer cancel()
			if tc.name == "cancelled" {
				cancel()
			}
			_, err := sp.Transcribe(ctx, wav)
			if got != tc.want || (err == nil) != (tc.want > 0) {
				t.Fatal(got, err)
			}
		})
	}
}
