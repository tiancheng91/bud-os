package providers

import (
	"bufio"
	"bytes"
	"context"
	"encoding/hex"
	"encoding/json"
	"io"
)

// MiniMax sends one JSON object per SSE data line, with hex PCM rather than
// a raw audio body. Never request or replay a complete copy at the end.
func (s Speech) miniMax(ctx context.Context, text, voice string, emit func([]byte) error) error {
	body, err := json.Marshal(map[string]any{
		"model": s.Model, "text": text, "stream": true,
		"stream_options": map[string]bool{"exclude_aggregated_audio": true},
		"voice_setting":  map[string]string{"voice_id": voice},
		"audio_setting":  map[string]any{"format": "pcm", "sample_rate": 24000, "channel": 1},
	})
	if err != nil {
		return err
	}
	r, err := s.post(ctx, "application/json", bytes.NewReader(body))
	if err != nil {
		return err
	}
	defer r.Close()
	return miniMaxPCM(ctx, r, emit)
}

func miniMaxPCM(ctx context.Context, r io.Reader, emit func([]byte) error) error {
	const limit = 24000 * 2 * 60
	scanner := bufio.NewScanner(io.LimitReader(r, 2*limit+1<<20))
	scanner.Buffer(make([]byte, 8192), 512<<10)
	total := 0
	var carry []byte
	for scanner.Scan() {
		if err := ctx.Err(); err != nil {
			return err
		}
		line, ok := bytes.CutPrefix(scanner.Bytes(), []byte("data:"))
		if !ok {
			continue
		}
		var msg struct {
			Base struct {
				Code int `json:"status_code"`
			} `json:"base_resp"`
			Data struct {
				Status int
				Audio  string
			}
			Info struct {
				Rate     int    `json:"audio_sample_rate"`
				Channels int    `json:"audio_channel"`
				Format   string `json:"audio_format"`
			} `json:"extra_info"`
		}
		if json.Unmarshal(line, &msg) != nil || msg.Base.Code != 0 ||
			msg.Info.Rate != 0 && msg.Info.Rate != 24000 ||
			msg.Info.Channels > 1 || msg.Info.Format != "" && msg.Info.Format != "pcm" {
			return ErrProtocol
		}
		switch msg.Data.Status {
		case 2:
			if total == 0 || len(carry) != 0 {
				return ErrProtocol
			}
			return nil
		case 1:
		default:
			return ErrProtocol
		}
		pcm, err := hex.AppendDecode(carry, []byte(msg.Data.Audio))
		if err != nil || total+len(pcm) > limit {
			return ErrProtocol
		}
		n := len(pcm) &^ 1
		carry = nil
		if n != len(pcm) {
			carry = []byte{pcm[n]}
		}
		total += n
		for n > 0 {
			if err := ctx.Err(); err != nil {
				return err
			}
			size := min(n, 4096)
			if err := emit(pcm[:size:size]); err != nil {
				return err
			}
			pcm, n = pcm[size:], n-size
		}
	}
	if ctx.Err() != nil {
		return ctx.Err()
	}
	if scanner.Err() != nil {
		return scanner.Err()
	}
	return ErrProtocol // EOF without a final status is a truncated stream.
}
