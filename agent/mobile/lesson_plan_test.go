package mobile

import (
	"bud/config"
	"bud/learning"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func TestLessonPlannerHTTP(t *testing.T) {
	const req = `{"months":8,"topic":"duck","enabled":["sounds","vocabulary","storybook"],"minutes":5}`
	var calls atomic.Int32
	started := make(chan struct{})
	release := make(chan struct{})
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		n := calls.Add(1)
		var body struct {
			Messages []struct{ Role, Content string }
			Tools    []any
			Thinking struct{ Type string }
		}
		if json.NewDecoder(r.Body).Decode(&body) != nil || len(body.Messages) != 2 || len(body.Tools) != 0 || body.Thinking.Type != "disabled" || strings.Contains(body.Messages[1].Content, "嘎嘎") {
			t.Error("unexpected context or tools")
		}
		if n == 2 {
			w.WriteHeader(503)
			return
		}
		if n == 3 {
			close(started)
			<-release
		}
		w.Header().Set("Content-Type", "text/event-stream")
		fmt.Fprint(w, "data: "+`{"id":"chatcmpl-bud","object":"chat.completion.chunk","model":"deepseek-flash","choices":[{"index":0,"delta":{"role":"assistant","content":"[[\u00220\u0022,\u0022vocabulary\u0022,\u0022sounds\u0022]]"},"finish_reason":"stop"}]}`+"\n\ndata: [DONE]\n\n")
	}))
	defer srv.Close()
	a, s := setup(t)
	a.next.Chat = config.Target{Service: config.Service{Provider: "deepseek", Model: "deepseek-flash"}, URL: srv.URL, Token: "test"}
	for id := int64(1); id <= 2; id++ {
		check(t, a.StartLessonPlan(id, "", req))
		select {
		case ev := <-s.ch:
			var plan learning.Schedule
			raw, ok := ev.Payload.(string)
			if !ok || ev.Type != "lesson_plan" || json.Unmarshal([]byte(raw), &plan) != nil || plan.AI != (id == 1) || len(plan.Steps) < 2 || id == 1 && plan.Steps[0].Skill != "vocabulary" || calls.Load() != int32(id) {
				t.Fatal(ev, calls.Load())
			}
		case <-time.After(5 * time.Second):
			t.Fatal("missing plan")
		}
	}
	check(t, a.StartLessonPlan(3, "", req))
	select {
	case <-started:
	case <-time.After(5 * time.Second):
		close(release)
		t.Fatal("not started")
	}
	a.Cancel(3)
	close(release)
	select {
	case ev := <-s.ch:
		t.Fatal("stale", ev)
	case <-time.After(80 * time.Millisecond):
	}
}
