package providers

import (
	"bud/config"
	"bud/tools"
	"context"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
)

func TestFlashHTTP(t *testing.T) {
	for _, code := range []int{200, 401, 429} {
		var n atomic.Int32
		srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			n.Add(1)
			if r.Method != "POST" || r.URL.Path != "/chat/completions" {
				t.Error(r.URL)
			}
			if code != 200 {
				w.WriteHeader(code)
				return
			}
			r.URL.Host = "mock.invalid"
			res, e := (fixture{}).RoundTrip(r)
			if e != nil {
				t.Error(e)
				w.WriteHeader(400)
				return
			}
			defer res.Body.Close()
			w.Header().Set("Content-Type", "text/event-stream")
			buf := make([]byte, 60)
			for {
				m, e := res.Body.Read(buf)
				w.Write(buf[:m])
				w.(http.Flusher).Flush()
				if e != nil {
					break
				}
			}
		}))
		f := Flash{Target: config.Target{URL: srv.URL, Service: config.Service{Model: "deepseek-flash"}}}
		count := 0
		err := f.Stream(context.Background(), nil, "测试切歌", func(s string) error { return nil }, func(_ string, a tools.Action) (string, error) {
			if a.Op == "next" {
				count++
			}
			return "ok", nil
		})
		srv.Close()
		if code == 200 && (err != nil || count != 1 || n.Load() != 2) || code != 200 && (err == nil || count != 0 || n.Load() != 1) {
			t.Fatal(code, n.Load(), count, err)
		}
	}
}

func TestCatalogCalls(t *testing.T) {
	for _, v := range []struct{ reply, want string }{
		{"ok", "search_library play_match "},
		{`{"count":2}`, "search_library play_match "},
		{`{"count":0}`, "search_library "},
		{"error", "search_library "},
	} {
		f := Flash{Target: config.Target{Service: config.Service{Provider: "mock", Model: "deepseek-flash"}}}
		var calls string
		err := f.Stream(context.Background(), nil, "测试曲库查询", func(string) error { return nil }, func(id string, a tools.Action) (string, error) {
			if id == "" || a.Genre != "轻音乐" {
				t.Errorf("invalid action %q %+v", id, a)
			}
			calls += a.Op + " "
			return v.reply, nil
		})
		if err != nil || calls != v.want {
			t.Errorf("%s: got %q, want %q, error %v", v.reply, calls, v.want, err)
		}
	}
}

func TestSummaryIsolation(t *testing.T) {
	f := Flash{Target: config.Target{Service: config.Service{Provider: "mock", Model: "deepseek-flash"}}}
	old := []Exchange{{Question: "测试切歌", Answer: "播放下一首"}}
	s, err := f.Summarize(context.Background(), "", old)
	if err != nil || s != "前面在聊月亮的形状。" {
		t.Fatalf("unexpected summary %q %v", s, err)
	}
	f.Summary = s
	err = f.Stream(context.Background(), old, "月亮在哪里？", func(string) error { return nil }, func(string, tools.Action) (string, error) { t.Fatal("summary authorized a tool"); return "", nil })
	if err != nil {
		t.Fatal(err)
	}
}
