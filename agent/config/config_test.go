package config

import (
	"context"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
)

func file(t *testing.T, name string) string {
	t.Helper()
	b, e := os.ReadFile("../../config/" + name + ".yaml")
	if e != nil {
		t.Fatal(e)
	}
	return string(b)
}
func TestSelection(t *testing.T) {
	b, e := Bindings([]byte(file(t, "bindings.example")))
	if e != nil {
		t.Fatal(e)
	}
	p := Policy{Bindings: b, Private: true, Text: true, Audio: true, Secrets: map[string]string{"home_device": "local", "deepseek_home": "cloud"}}
	for _, n := range []string{"mock", "deepseek", "private-http", "private-ws"} {
		c, e := Parse([]byte(file(t, n)))
		if e != nil {
			t.Fatal(n, e)
		}
		a, e := c.Resolve(p)
		if e != nil {
			t.Fatal(e)
		}
		if n != "mock" {
			if _, e = c.Resolve(Policy{}); e == nil {
				t.Fatal("no consent")
			}
		}
		if strings.HasPrefix(n, "private") {
			if a.ASR.Token != "local" || a.TTS.Token != "local" || a.Chat.Token != "cloud" {
				t.Fatal("cross credentials")
			}
			p.Secrets["home_device"] = "cloud"
			if _, e = c.Resolve(p); e == nil {
				t.Fatal("reuse")
			}
			p.Secrets["home_device"] = "local"
		}
	}
	raw := file(t, "deepseek")
	c, e := Parse([]byte(strings.NewReplacer("protocol: deepseek-asr, ", "", "protocol: deepseek-tts, ", "").Replace(raw)))
	if e != nil || c.ASR.Protocol != "deepseek-asr" || c.TTS.Protocol != "deepseek-tts" {
		t.Fatal("defaults")
	}
	for _, v := range []string{raw + "key: value", strings.Replace(raw, "none", "cloud", 1), raw + "---\na: true", strings.Replace(raw, "schema: 1", "schema: 2", 1), raw + "wake: {}", strings.Repeat(" ", Limit) + raw} {
		if _, e = Parse([]byte(v)); e == nil {
			t.Fatal("unsafe YAML")
		}
	}
}

type transport func(*http.Request) (*http.Response, error)

func (f transport) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }
func TestFetch(t *testing.T) {
	c, _ := Parse([]byte(file(t, "mock")))
	old, _ := c.Resolve(Policy{})
	ctx := context.Background()
	for _, body := range []string{"schema: 1\nrevision: 2\nprofile: home", "schema: 1\nrevision: 1", "schema: 1\nrevision: 2\nwake: true", "schema: 1\nrevision: 2\nkey: x", strings.Repeat("x", Limit+1)} {
		r := Remote{URL: "http://192.168.1.1/bud", AllowHTTP: true, Transport: transport(func(req *http.Request) (*http.Response, error) {
			if req.Header.Get("Authorization") != "" {
				t.Error("leak")
			}
			return &http.Response{Body: io.NopCloser(strings.NewReader(body)), StatusCode: 200}, nil
		})}
		if v, e := r.Fetch(ctx, old, Policy{}); e == nil || v.Revision != 1 {
			t.Fatal("HTTP unsafe update")
		}
	}
	srv := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
		if req.Header.Get("If-None-Match") == "v2" {
			w.WriteHeader(304)
			return
		}
		w.Header().Set("ETag", "v2")
		io.WriteString(w, "schema: 1\nrevision: 2\nprofile: safe")
	}))
	defer srv.Close()
	r := Remote{URL: srv.URL, Approved: map[string]Config{"safe": c}, Transport: srv.Client().Transport}
	v, e := r.Fetch(ctx, old, Policy{})
	if e != nil || v.Revision != 2 || r.ETag != "v2" {
		t.Fatal("HTTPS", e)
	}
	if v, e = r.Fetch(ctx, v, Policy{}); e != nil || v.Revision != 2 {
		t.Fatal("304")
	}
}

func TestRetiredProfileRejected(t *testing.T) {
	raw := file(t, "deepseek")
	for _, v := range []string{
		raw + "\nminimax: {key_ref: old_voice}\n",
		strings.Replace(raw, "tts: {provider: deepseek, protocol: deepseek-tts", "tts: {provider: minimax, protocol: minimax-t2a", 1),
	} {
		if _, err := Parse([]byte(v)); err == nil {
			t.Fatal("retired provider must not silently fall back")
		}
	}
}
