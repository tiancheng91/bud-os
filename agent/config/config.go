// Package config resolves local trust decisions separately from service selection.
package config

import (
	"bytes"
	"context"
	"errors"
	"io"
	"net/http"
	"net/netip"
	"net/url"
	"strings"
	"time"

	"gopkg.in/yaml.v3"
)

const Limit = 65536

var invalid = errors.New("configuration rejected")

type Service struct {
	Provider, Protocol, Model, Fallback, Mode string
	Endpoint                                  string `yaml:"endpoint_ref"`
	Voice                                     string `yaml:"voice_id"`
	Chunk                                     []int  `yaml:"chunk_size"`
	Thinking                                  bool
}
type Config struct {
	Schema, Revision  int
	BackgroundSummary bool `yaml:"background_summary"`
	Locale            string
	DeepSeek, MiniMax struct {
		Key string `yaml:"key_ref"`
	}
	Chat, ASR, TTS Service
	Wake           struct {
		Engine, Phrase string
		Enabled        bool
	}
	Timers struct {
		Screen int `yaml:"screen_s"`
		Idle   int `yaml:"idle_s"`
		Follow int `yaml:"followup_s"`
	}
}
type Binding struct {
	URL   string
	Token string `yaml:"token_ref"`
}
type Policy struct {
	Bindings             map[string]Binding
	Secrets              map[string]string
	Audio, Text, Private bool
}
type Target struct {
	Service
	URL, Token string
}
type Plan struct {
	BackgroundSummary bool
	Chat, ASR, TTS    Target
	Revision          int
}

func decode(raw []byte, dst any) error {
	if len(raw) > Limit {
		return invalid
	}
	d := yaml.NewDecoder(bytes.NewReader(raw))
	d.KnownFields(true)
	if d.Decode(dst) != nil || d.Decode(new(any)) != io.EOF {
		return invalid
	}
	return nil
}
func Bindings(raw []byte) (map[string]Binding, error) {
	var b map[string]Binding
	err := decode(raw, &b)
	return b, err
}
func Parse(raw []byte) (Config, error) {
	var c Config
	c.Locale = "zh-CN"
	c.Wake.Engine = "sherpa_onnx"
	c.Wake.Phrase = "你好芽芽"
	c.Timers.Screen = 30
	c.Timers.Idle = 900
	c.Timers.Follow = 8
	if decode(raw, &c) != nil || c.Schema != 1 || c.Revision < 1 || c.Locale != "zh-CN" || c.Wake.Engine != "sherpa_onnx" || c.Wake.Phrase != "你好芽芽" || c.Timers.Screen != 30 || c.Timers.Idle != 900 || c.Timers.Follow != 8 {
		return Config{}, invalid
	}
	for i, s := range []*Service{&c.Chat, &c.ASR, &c.TTS} {
		if s.Thinking || (s.Fallback != "" && s.Fallback != "none") || len(s.Model) > 96 || len(s.Voice) > 48 {
			return Config{}, invalid
		}
		if s.Provider != "funasr" && (s.Mode != "" || len(s.Chunk) > 0) {
			return Config{}, invalid
		}
		if i != 2 && s.Voice != "" {
			return Config{}, invalid
		}
		switch s.Provider {
		case "mock":
			if s.Endpoint != "" || s.Protocol != "" {
				return Config{}, invalid
			}
		case "deepseek":
			want := []string{"chat-completions", "deepseek-asr", "deepseek-tts"}[i]
			if s.Protocol == "" {
				s.Protocol = want
			}
			if s.Protocol != want || c.DeepSeek.Key == "" || s.Endpoint != "" {
				return Config{}, invalid
			}
			if i == 0 && s.Model == "" {
				s.Model = "deepseek-flash"
			}
			if i == 2 && s.Voice == "" {
				s.Voice = "stella"
			}
			if i == 2 && s.Voice != "stella" && s.Voice != "tide" || i != 0 && s.Model != "" {
				return Config{}, invalid
			}
		case "minimax":
			if i != 2 || s.Protocol != "minimax-t2a" || s.Endpoint != "" ||
				c.MiniMax.Key == "" || c.MiniMax.Key == c.DeepSeek.Key ||
				!strings.HasPrefix(s.Model, "speech-") || strings.TrimSpace(s.Voice) == "" {
				return Config{}, invalid
			}
		case "funasr":
			if i != 1 || s.Endpoint == "" {
				return Config{}, invalid
			}
			switch s.Protocol {
			case "openai-transcription":
				if s.Model == "" || len(s.Chunk) != 0 || s.Mode != "" {
					return Config{}, invalid
				}
			case "funasr-websocket":
				if s.Mode != "2pass" || len(s.Chunk) != 3 || s.Model != "" {
					return Config{}, invalid
				}
				for _, v := range s.Chunk {
					if v < 1 || v > 100 {
						return Config{}, invalid
					}
				}
			default:
				return Config{}, invalid
			}
		case "lan":
			if i != 2 || s.Protocol != "lan-tts" || s.Endpoint == "" || s.Voice == "" {
				return Config{}, invalid
			}
		case "openaicompat":
			if i != 0 || s.Endpoint == "" || s.Model == "" || s.Protocol != "chat-completions" {
				return Config{}, invalid
			}
		default:
			return Config{}, invalid
		}
	}
	return c, nil
}

// Resolve is called once per candidate. Never forward the cloud credential to a paired endpoint.
func (c Config) Resolve(p Policy) (Plan, error) {
	plan := Plan{Revision: c.Revision, BackgroundSummary: c.BackgroundSummary}
	for i, t := range []*Target{&plan.Chat, &plan.ASR, &plan.TTS} {
		t.Service = []Service{c.Chat, c.ASR, c.TTS}[i]
		if t.Provider == "mock" {
			continue
		}
		if t.Provider == "minimax" {
			if i != 2 || !p.Text {
				return Plan{}, invalid
			}
			t.URL = "https://api.minimax.cn/v1/t2a_v2"
			t.Token = p.Secrets[c.MiniMax.Key]
			if t.Token == p.Secrets[c.DeepSeek.Key] {
				return Plan{}, invalid
			}
		} else if t.Provider == "deepseek" {
			if (i == 1 && !p.Audio) || (i != 1 && !p.Text) {
				return Plan{}, invalid
			}
			t.URL = "https://api.deepseek.com" + []string{"", "/v1/tools/asr", "/v1/tools/tts"}[i]
			t.Token = p.Secrets[c.DeepSeek.Key]
		} else {
			b, ok := p.Bindings[t.Endpoint]
			u, err := url.Parse(b.URL)
			scheme := "https"
			if t.Protocol == "funasr-websocket" {
				scheme = "wss"
			}
			if !p.Private || !ok || err != nil || u.Scheme != scheme || u.Hostname() == "" || u.User != nil || u.RawQuery != "" || u.Fragment != "" || b.Token == "" || b.Token == c.DeepSeek.Key || b.Token == c.MiniMax.Key {
				return Plan{}, invalid
			}
			t.URL = b.URL
			t.Token = p.Secrets[b.Token]
			if t.Token == p.Secrets[c.DeepSeek.Key] || t.Token == p.Secrets[c.MiniMax.Key] {
				return Plan{}, invalid
			}
		}
		if strings.TrimSpace(t.Token) == "" || strings.ContainsAny(t.Token, "\r\n") {
			return Plan{}, invalid
		}
	}
	return plan, nil
}

// Remote input selects locally approved profiles. Plain LAN HTTP may only
// refresh the revision of the existing profile, never select another one.
type Remote struct {
	URL, ETag string
	AllowHTTP bool
	Approved  map[string]Config
	Override  *Config
	Transport http.RoundTripper
}

func (r *Remote) Fetch(ctx context.Context, old Plan, p Policy) (Plan, error) {
	u, e := url.Parse(r.URL)
	if e != nil || u.User != nil || u.Hostname() == "" || u.RawQuery != "" || u.Fragment != "" {
		return old, invalid
	}
	if u.Scheme != "https" {
		ip, err := netip.ParseAddr(u.Hostname())
		if u.Scheme != "http" || !r.AllowHTTP || err != nil || !ip.IsPrivate() {
			return old, invalid
		}
	}
	cl := http.Client{Transport: r.Transport, Timeout: 3 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return invalid }}
	req, e := http.NewRequestWithContext(ctx, "GET", r.URL, nil)
	if e != nil {
		return old, invalid
	}
	if r.ETag != "" {
		req.Header.Set("If-None-Match", r.ETag)
	}
	resp, e := cl.Do(req)
	if e != nil {
		return old, invalid
	}
	defer resp.Body.Close()
	if resp.StatusCode == 304 {
		return old, nil
	}
	if resp.StatusCode != 200 {
		return old, invalid
	}
	data, e := io.ReadAll(io.LimitReader(resp.Body, Limit+1))
	var patch struct {
		Schema, Revision int
		Profile          string
	}
	if e != nil || decode(data, &patch) != nil || patch.Schema != 1 || patch.Revision <= old.Revision {
		return old, invalid
	}
	next := old
	if patch.Profile != "" {
		cfg, ok := r.Approved[patch.Profile]
		if !ok || u.Scheme != "https" {
			return old, invalid
		}
		if r.Override != nil {
			cfg = *r.Override
		}
		next, e = cfg.Resolve(p)
		if e != nil {
			return old, invalid
		}
	}
	next.Revision = patch.Revision
	r.ETag = resp.Header.Get("ETag")
	return next, nil
}
