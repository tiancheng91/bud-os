package mobile

import (
	"bud/config"
	"bud/tools"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
)

func TestWakeUtterance(t *testing.T) {
	for _, q := range []string{"你好芽芽，下一首", "停", "不", "暂停", "放儿歌", "我在看月亮", "我在这里", "来了几只猫", "不要停", "你好", "1+1"} {
		if !validUtterance(tools.Clean(q), true) {
			t.Errorf("lost valid input %q", q)
		}
	}
	for _, q := range []string{"猫", "我在", "来了", "水"} {
		if !validUtterance(q, false) {
			t.Errorf("overfiltered follow-up %q", q)
		}
	}
}

func TestWakeInvalidASRStopsBeforeChat(t *testing.T) {
	answers := []string{"", "…？", "你好，芽芽！", "丫丫", "你好芽芽", "我在！", "在呀。", "来了", "嗯，啊", "[噪声]", "在", "你好芽芽，我在。", "你好芽芽，月亮在哪儿"}
	var n, other atomic.Int32
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/asr" {
			other.Add(1)
			http.Error(w, "unexpected request", 400)
			return
		}
		i := int(n.Add(1)) - 1
		if i >= len(answers) {
			http.Error(w, "duplicate", 400)
			return
		}
		json.NewEncoder(w).Encode(map[string]any{"text": answers[i], "duration_ms": 600})
	}))
	defer server.Close()
	e, events := setup(t)
	usage := new(testUsage)
	check(t, e.SetUsageSink(usage))
	e.next.ASR = config.Target{Service: config.Service{Provider: "deepseek", Protocol: "deepseek-asr"}, URL: server.URL + "/asr"}
	e.next.Chat = config.Target{Service: config.Service{Provider: "deepseek", Model: "deepseek-flash"}, URL: server.URL}
	dir := t.TempDir()
	for i, answer := range answers {
		id := int64(i + 1)
		check(t, e.StartSpeechTurn(id, dir, false, true))
		check(t, e.SubmitWav(id, wav()))
		got := collect(t, e, events, id)
		if i == len(answers)-1 {
			if !strings.Contains(got, "final=月亮在哪儿;") || other.Load() != 1 || usage.turns.Load() != 1 {
				t.Fatal("valid question did not reach chat", got, other.Load())
			}
			continue
		}
		if got != "listening=<nil>;empty=<nil>;done=<nil>;" || other.Load() != 0 || usage.turns.Load() != 0 {
			t.Fatal(answer, got, other.Load())
		}
		e.mu.Lock()
		_, history := e.window.Snapshot()
		e.mu.Unlock()
		if len(history) != 0 || usage.asrMillis.Load() != 600*id {
			t.Fatal("invalid history or ASR accounting")
		}
	}
}
