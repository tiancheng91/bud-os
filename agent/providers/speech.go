package providers

import (
	"bud/config"
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"mime/multipart"
	"net/http"
	"time"
)

type ASR interface {
	Transcribe(ctx context.Context, wav []byte) (string, error)
}
type StreamingASR interface {
	Open(ctx context.Context, turnID string, emit func(ASREvent)) (ASRStream, error)
}
type ASRStream interface {
	PushPCM(pcm16le []byte) error
	FinishInput() error
	Cancel()
}
type ASREvent struct {
	TurnID     string
	Seq        int64
	Kind, Text string
}
type TTS interface {
	Synthesize(ctx context.Context, text, voice string, emitPCM func([]byte) error) error
}

var ErrProtocol = errors.New("invalid speech input or response")

const MaxPCM = 16000 * 2 * 15

func WAV(b []byte) bool {
	if len(b) < 46 || len(b) > MaxPCM+44 || len(b)%2 != 0 {
		return false
	}
	u := binary.LittleEndian
	return string(b[:4]) == "RIFF" && int(u.Uint32(b[4:])) == len(b)-8 && string(b[8:16]) == "WAVEfmt " && u.Uint32(b[16:]) == 16 && u.Uint16(b[20:]) == 1 && u.Uint16(b[22:]) == 1 && u.Uint32(b[24:]) == 16000 && u.Uint32(b[28:]) == 32000 && u.Uint16(b[32:]) == 2 && u.Uint16(b[34:]) == 16 && string(b[36:40]) == "data" && int(u.Uint32(b[40:])) == len(b)-44
}
func client(rt http.RoundTripper) *http.Client {
	return &http.Client{Transport: rt, Timeout: 20 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return ErrProtocol }}
}

type Speech struct {
	Meter Meter
	config.Target
	Transport http.RoundTripper
}

func (s Speech) post(ctx context.Context, kind string, body io.Reader) (io.ReadCloser, error) {
	req, e := http.NewRequestWithContext(ctx, "POST", s.URL, body)
	if e != nil {
		return nil, e
	}
	req.Header.Set("Authorization", "Bearer "+s.Token)
	req.Header.Set("Content-Type", kind)
	r, e := client(s.Transport).Do(req)
	if e != nil {
		return nil, e
	}
	if r.StatusCode != 200 {
		r.Body.Close()
		return nil, fmt.Errorf("http %d", r.StatusCode)
	}
	return r.Body, nil
}
func (s Speech) Transcribe(ctx context.Context, wav []byte) (string, error) {
	if !WAV(wav) {
		return "", ErrProtocol
	}
	var buf bytes.Buffer
	w := multipart.NewWriter(&buf)
	p, e := w.CreateFormFile("file", "voice.wav")
	if e != nil {
		return "", e
	}
	p.Write(wav)
	switch s.Protocol {
	case "openai-transcription":
		w.WriteField("model", s.Model)
		w.WriteField("response_format", "verbose_json")
	case "deepseek-asr":
	default:
		return "", ErrProtocol
	}
	w.Close()
	r, e := s.post(ctx, w.FormDataContentType(), &buf)
	if e != nil {
		return "", e
	}
	defer r.Close()
	b, e := io.ReadAll(io.LimitReader(r, 16385))
	var v struct {
		Text     string
		Duration int64 `json:"duration_ms"`
	}
	if e != nil || len(b) > 16384 || json.Unmarshal(b, &v) != nil {
		return "", ErrProtocol
	}
	if s.Protocol == "deepseek-asr" {
		ms := v.Duration
		if ms <= 0 || ms > 15000 {
			ms = int64(len(wav)-44+31) / 32
		}
		s.Meter.Count("asr", (ms+999)/1000)
	}
	return v.Text, ctx.Err()
}
func (s Speech) Synthesize(ctx context.Context, text, voice string, emit func([]byte) error) error {
	return s.synthesize(ctx, text, voice, emit, 48000*60)
}

// StreamReminder writes to an encrypted disk sink, never a whole-clip memory buffer.
func (s Speech) StreamReminder(ctx context.Context, text, voice string, emit func([]byte) error) error {
	return s.synthesize(ctx, text, voice, emit, 0)
}

func (s Speech) synthesize(ctx context.Context, text, voice string, emit func([]byte) error, limit int) error {
	if s.Protocol != "deepseek-tts" && s.Protocol != "lan-tts" {
		return ErrProtocol
	}
	data, _ := json.Marshal(map[string]string{"text": text, "voice_id": voice, "format": "pcm"})
	r, e := s.post(ctx, "application/json", bytes.NewReader(data))
	if e != nil {
		return e
	}
	defer r.Close()
	if s.Protocol == "deepseek-tts" {
		s.Meter.Count("tts", speechUnits(text))
	}
	// HTTP chunks can split an int16 sample. Carry one byte, never pad it.
	buf := make([]byte, 4096)
	carry, total := 0, 0
	for {
		n, err := r.Read(buf[carry:])
		total += n
		n += carry
		carry = n % 2
		if limit > 0 && total > limit {
			return ErrProtocol
		}
		if ctx.Err() != nil {
			return ctx.Err()
		}
		if n > 1 {
			if e = emit(bytes.Clone(buf[:n-carry])); e != nil {
				return e
			}
		}
		if carry > 0 {
			buf[0] = buf[n-1]
		}
		if err == io.EOF {
			if carry != 0 || total == 0 {
				return ErrProtocol
			}
			return nil
		}
		if err != nil {
			return err
		}
	}
}
