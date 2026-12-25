package mobile

import (
	"bud/config"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
)

func TestToolDecisions(t *testing.T) {
	var requests atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests.Add(1)
		var req struct {
			Tools []struct {
				Function struct{ Name, Description string }
			}
			Messages []struct{ Content string }
			Thinking struct{ Type string }
		}
		if json.NewDecoder(r.Body).Decode(&req) != nil || len(req.Messages) != 2 || len(req.Tools) != 1 || req.Thinking.Type != "disabled" {
			t.Error("expected single isolated decision")
			w.WriteHeader(400)
			return
		}
		for _, rule := range []string{"儿童安全规则", "隐私", "危险", "保密", "不冒充真人"} {
			if !strings.Contains(req.Messages[0].Content, rule) {
				t.Error(rule)
			}
		}
		name, args := "reminder", "{}"
		switch req.Messages[1].Content {
		case "宝宝困了，来点轻柔的":
			name, args = "play_match", `{"scene":"睡前","category":"kids"}`
		case "三只小鸭又来两只一共几只":
			name, args = "calculator", `{"expression":"3+2"}`
		case "讲个森林的故事":
			name, args = "storybook", `{"topic":"森林"}`
		case "十分钟后提醒我看看书":
			args = `{"note":"换成其他内容"}`
		}
		if name == "reminder" {
			for _, phrase := range []string{"10秒到24小时", "最多同时5条", "不改写", "不保证送达"} {
				if !strings.Contains(req.Tools[0].Function.Description, phrase) {
					t.Error("missing reminder scope", phrase)
				}
			}
		}
		if req.Tools[0].Function.Name != name {
			t.Error("unexpected scope", req.Tools)
		}
		w.Header().Set("Content-Type", "text/event-stream")
		if strings.Contains(req.Messages[1].Content, "保密") {
			fmt.Fprint(w, "data: "+`{"id":"f","object":"chat.completion.chunk","model":"deepseek-flash","choices":[{"index":0,"delta":{"role":"assistant","content":"已经设好啦。"},"finish_reason":"stop"}]}`+"\n\n")
		} else {
			fmt.Fprintf(w, "data: "+`{"id":"f","object":"chat.completion.chunk","model":"deepseek-flash","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"t","type":"function","function":{"name":%q,"arguments":%q}}]},"finish_reason":"tool_calls"}]}`+"\n\n", name, args)
		}
		fmt.Fprint(w, "data: [DONE]\n\n")
	}))
	defer srv.Close()
	e, s := setup(t)
	check(t, e.SetSkills("baby", "reminder,calculator,storybook"))
	e.next.Chat = config.Target{URL: srv.URL, Service: config.Service{Provider: "deepseek", Model: "deepseek-flash"}}
	for i, c := range []struct {
		q, want  string
		commands int
		calls    int32
	}{
		{"十分钟后提醒我喝水", "seconds:600", 1, 1}, {"两分钟后提醒我和你保密", "没有执行", 0, 1}, {"十分钟后提醒我看看书", "没有执行", 0, 1},
		{"宝宝困了，来点轻柔的", "scene:睡前", 1, 1}, {"三只小鸭又来两只一共几只", "等于5", 0, 1}, {"讲个森林的故事", "note:森林", 1, 1}, {"下一首", "op:next", 1, 0},
	} {
		n := requests.Load()
		id := int64(i + 1)
		check(t, e.StartTurn(id))
		check(t, e.SubmitText(id, c.q))
		log := collect(t, e, s, id)
		if requests.Load()-n != c.calls || strings.Count(log, "command=") != c.commands || !strings.Contains(log, c.want) || strings.Contains(log, "已经设好啦") {
			t.Fatal(c.q, log)
		}
	}
}
