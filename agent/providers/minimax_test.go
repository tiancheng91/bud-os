package providers

import (
	"bud/config"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func audioFrame(s string) string {
	return fmt.Sprintf("data: {\"data\":{\"status\":1,\"audio\":%q},\"base_resp\":{\"status_code\":0}}\r\n\r\n", s)
}

const finalFrame = "data: {\"data\":{\"status\":2,\"audio\":\"01020304\"}}\n\n"

func TestMiniMaxStreaming(t *testing.T) {
	heard := make(chan struct{})
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var q struct {
			Model, Text string
			Stream      bool
			Options     map[string]bool   `json:"stream_options"`
			Voice       map[string]string `json:"voice_setting"`
			Audio       map[string]any    `json:"audio_setting"`
		}
		if r.Method != "POST" || r.URL.Path != "/v1/t2a_v2" || r.Header.Get("Authorization") != "Bearer mock-voice" || json.NewDecoder(r.Body).Decode(&q) != nil ||
			!q.Stream || q.Model != "speech-2.8-turbo" || q.Text != "你好" || q.Voice["voice_id"] != "test" || !q.Options["exclude_aggregated_audio"] ||
			q.Audio["format"] != "pcm" || q.Audio["sample_rate"] != float64(24000) || q.Audio["channel"] != float64(1) {
			t.Error("bad request")
			http.Error(w, "", 400)
			return
		}
		w.Header().Set("Content-Type", "text/event-stream")
		io.WriteString(w, ": ping\n\n"+audioFrame("010203"))
		w.(http.Flusher).Flush()
		select {
		case <-heard:
		case <-time.After(2 * time.Second):
			t.Error("waited for full response")
		}
		io.WriteString(w, audioFrame("04")+finalFrame)
	}))
	defer srv.Close()
	var provider TTS = Speech{Target: config.Target{Service: config.Service{Model: "speech-2.8-turbo", Protocol: "minimax-t2a"}, URL: srv.URL + "/v1/t2a_v2", Token: "mock-voice"}}
	var got []byte
	err := provider.Synthesize(context.Background(), "你好", "test", func(p []byte) error {
		if len(p) != 2 {
			t.Error("unaligned")
		}
		if len(got) == 0 {
			close(heard)
		}
		got = append(got, p...)
		return nil
	})
	if err != nil || !bytes.Equal(got, []byte{1, 2, 3, 4}) {
		t.Fatal(got, err)
	}
}

func TestMiniMaxRejectsTruncationAndStops(t *testing.T) {
	for _, s := range []string{finalFrame, audioFrame("01") + finalFrame, audioFrame("00gg") + finalFrame, audioFrame("0102"),
		"data: {\"base_resp\":{\"status_code\":1004}}\n" + audioFrame("0102") + finalFrame,
		strings.Replace(audioFrame("0102"), "base_resp", "extra_info\":{\"audio_sample_rate\":16000},\"base_resp", 1) + finalFrame,
	} {
		if err := miniMaxPCM(context.Background(), strings.NewReader(s), func([]byte) error { return nil }); err == nil {
			t.Fatal("malformed SSE accepted")
		}
	}
	for _, interrupt := range []bool{true, false} {
		ctx, cancel := context.WithCancel(context.Background())
		want := errors.New("player closed")
		if interrupt {
			want = context.Canceled
		}
		n := 0
		err := miniMaxPCM(ctx, strings.NewReader(audioFrame(strings.Repeat("00", 8192))+finalFrame), func([]byte) error {
			n++
			if interrupt {
				cancel()
				return nil
			}
			return want
		})
		cancel()
		if n != 1 || !errors.Is(err, want) {
			t.Fatal(n, err)
		}
	}
}
