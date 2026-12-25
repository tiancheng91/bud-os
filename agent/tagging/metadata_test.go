package tagging

import (
	"bud/config"
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"sync/atomic"
	"testing"
)

func TestOfflineMock(t *testing.T) {
	rows := []Metadata{
		{Title: "睡前摇篮曲"}, {Group: "轻音乐"}, {Title: "古典钢琴 1"},
		{Title: "爵士乐"}, {Group: "自然白噪音"}, {Group: "未知"},
		{Genre: "手工", Group: "轻音乐"}, {Title: "轻音乐", Group: "摇篮曲"},
	}
	suggestions, err := Mock(rows)
	if err != nil || len(suggestions) != 7 {
		t.Fatal(suggestions, err)
	}
	for i, g := range []string{"摇篮曲", "轻音乐", "古典钢琴", "爵士", "自然白噪音"} {
		if suggestions[i].Index != i || suggestions[i].Genre != g || suggestions[i].Confidence != 1 {
			t.Fatal(suggestions[i])
		}
	}
	if suggestions[5].Genre != "" || suggestions[6].Genre != "" || suggestions[0].Scene != "睡前" {
		t.Fatal(suggestions)
	}
}

func mockTarget() config.Target {
	return config.Target{Service: config.Service{Provider: "deepseek", Model: "deepseek-flash"}, Token: "fixture", URL: "https://api.deepseek.com"}
}

type localOnly func(*http.Request) (*http.Response, error)

func (f localOnly) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

func TestConsentAndLimits(t *testing.T) {
	never := localOnly(func(*http.Request) (*http.Response, error) {
		t.Error("unexpected outbound request")
		return nil, ErrUnavailable
	})
	target := mockTarget()
	rows := []Metadata{{Title: "曲目"}}
	ctx := context.Background()
	if _, e := suggest(ctx, target, false, rows, never); !errors.Is(e, ErrConsent) {
		t.Fatal(e)
	}
	for _, bad := range [][]Metadata{
		nil, make([]Metadata, 13), {{Group: "content://media/10"}}, {{Title: "/mnt/recording.wav"}},
		{{Genre: "data:audio/wav;base64,AAA"}}, {{Artist: "a\nb"}}, {{Album: strings.Repeat("歌", 129)}},
	} {
		if _, e := suggest(ctx, target, true, bad, never); !errors.Is(e, ErrInput) {
			t.Fatal(bad, e)
		}
	}
	if _, e := Mock([]Metadata{{Title: strings.Repeat("歌", 128)}}); e != nil {
		t.Fatal(e)
	}
	canceled, stop := context.WithCancel(ctx)
	stop()
	if _, e := suggest(canceled, target, true, rows, never); !errors.Is(e, context.Canceled) {
		t.Fatal(e)
	}
	target.URL = "https://untrusted.example"
	if _, e := suggest(ctx, target, true, rows, never); !errors.Is(e, ErrInput) {
		t.Fatal(e)
	}
}

func TestJSONContract(t *testing.T) {
	good := `{"index":0,"album":"","artist":"","genre":"爵士","confidence":0.9}`
	for _, bad := range []string{
		"null", "[]", good, "[" + good + "," + good + "]", "[" + good + "]TAIL",
		"[" + strings.Replace(good, "0.9", "null", 1) + "]",
		"[" + strings.Replace(good, "0.9", "1.1", 1) + "]",
		"[" + strings.Replace(good, `"index":0`, `"index":1`, 1) + "]",
		"[" + strings.Replace(good, `"index":0`, `"index":0,"index":0`, 1) + "]",
		"[" + strings.Replace(good, `"index":0`, `"Index":0`, 1) + "]",
		"[" + strings.Replace(good, `"artist":"",`, "", 1) + "]",
		"[" + strings.Replace(good, `"genre"`, `"extra":true,"genre"`, 1) + "]",
	} {
		if _, e := parse([]Metadata{{}}, bad); !errors.Is(e, ErrOutput) {
			t.Errorf("accepted %s", bad)
		}
	}
}

func TestFlashMetadataHTTP(t *testing.T) {
	rows := []Metadata{{Title: "测试甲", Group: "专辑=静夜｜歌手=甲"}, {Title: "测试乙"}, {Title: "测试丙"}, {Title: "测试丁", Genre: "手动标注"}, {Title: "测试戊"}}
	output := []Suggestion{
		{Index: 0, Album: "静夜", Artist: "甲", Genre: "爵士", Confidence: 0.95},
		{Index: 1, Album: "静夜", Artist: "甲", Genre: "轻音乐", Confidence: 0.91},
		{Index: 2, Genre: "民谣", Confidence: 0.5}, {Index: 3, Genre: "流行", Confidence: 1}, {Index: 4},
	}
	modelJSON, _ := json.Marshal(output)
	var calls atomic.Int32
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls.Add(1)
		var request struct {
			Model    string
			Thinking struct{ Type string }
			Messages []struct{ Role, Content string }
			Tools    []any
		}
		if r.Method != "POST" || r.URL.Path != "/chat/completions" || json.NewDecoder(r.Body).Decode(&request) != nil || request.Model != "deepseek-flash" || request.Thinking.Type != "disabled" || len(request.Messages) != 2 || len(request.Tools) != 0 {
			t.Error("invalid model request")
			w.WriteHeader(400)
			return
		}
		expected, _ := json.Marshal(rows)
		if request.Messages[0].Content != instruction || !strings.Contains(instruction, "磨耳朵") {
			t.Error("missing embedded instructions")
		}
		if request.Messages[1].Role != "user" || request.Messages[1].Content != string(expected) {
			t.Error("unexpected metadata")
		}
		w.Header().Set("Content-Type", "application/json")
		json.NewEncoder(w).Encode(map[string]any{"id": "mock", "object": "chat.completion", "model": "deepseek-flash", "choices": []any{map[string]any{"index": 0, "message": map[string]string{"role": "assistant", "content": string(modelJSON)}, "finish_reason": "stop"}}})
	}))
	defer srv.Close()
	loopback, _ := url.Parse(srv.URL)
	transport := localOnly(func(r *http.Request) (*http.Response, error) {
		req := r.Clone(r.Context())
		req.URL.Host, req.URL.Scheme, req.Host = loopback.Host, loopback.Scheme, loopback.Host
		return srv.Client().Transport.RoundTrip(req)
	})
	out, e := suggest(context.Background(), mockTarget(), true, rows, transport)
	if e != nil || calls.Load() != 1 || len(out) != 2 || out[0] != output[0] || out[1] != (Suggestion{Index: 1, Genre: "轻音乐", Confidence: 0.91}) {
		t.Fatal(out, e, calls.Load())
	}
}

func TestListeningTags(t *testing.T) {
	rows := []Metadata{
		{Title: "英语儿歌", Group: "人声 磨耳朵 舒缓"},
		{Title: "小星星"},
		{Title: "童谣 中文 英文", Group: "游戏 睡前"},
		{Title: "中文 纯音乐", Group: "欢快"},
		{Title: "不是英文儿歌"},
	}
	out, err := Mock(rows)
	if err != nil || len(out) != 3 || out[0] != (Suggestion{Index: 0, Language: "英文", ContentType: "儿歌", Vocal: "人声", Scene: "磨耳朵", Tempo: "舒缓", Confidence: 1}) ||
		out[1].Language != "" || out[1].Scene != "" || out[2].Vocal != "纯音乐" || out[2].Language != "" {
		t.Fatal(out, err)
	}
	complete := `[{"index":0,"album":"","artist":"","genre":"","confidence":1,"language":"英文","content_type":"儿歌","vocal":"人声","tempo":"舒缓","scene":"磨耳朵"}]`
	ai, err := parse(rows[:1], complete)
	if err != nil || len(ai) != 1 || ai[0] != out[0] {
		t.Fatal(ai, err)
	}
	if v, e := parse(rows[1:2], complete); e != nil || len(v) != 0 {
		t.Fatal("invented tags", v, e)
	}
	for _, bad := range []string{strings.Replace(complete, "舒缓", "8月龄适用", 1), strings.Replace(complete, "scene", "age", 1), strings.Replace(complete, "content_type", "contentType", 1)} {
		if _, e := parse(rows[:1], bad); !errors.Is(e, ErrOutput) {
			t.Fatal(bad, e)
		}
	}
}

func TestStorySelection(t *testing.T) {
	a := Metadata{Title: "01 小红帽 另一版", Story: true}
	b := Metadata{Title: "小红帽"}
	c := Metadata{Title: "第七集", Story: true}
	out, e := Mock([]Metadata{a, b, c})
	if e != nil || len(out) != 2 || !strings.Contains(out[0].Question, "小红帽") || out[1].Index != 2 || strings.Contains(out[1].Question, "小红帽") {
		t.Fatal(out, e)
	}
	for _, fabricated := range []string{"小狗怎么叫呀？我们一起来学一学吧。", "小红帽去了哪里？", "下一首"} {
		raw, _ := json.Marshal([]Suggestion{{Index: 0, Confidence: 1, Question: fabricated}})
		clean, e := parse([]Metadata{a}, string(raw))
		if e != nil || len(clean) != 1 || clean[0].Question == fabricated {
			t.Fatal(clean, e)
		}
		clean, e = parse([]Metadata{b}, string(raw))
		if e != nil || len(clean) != 0 {
			t.Fatal(clean, e)
		}
	}
}
