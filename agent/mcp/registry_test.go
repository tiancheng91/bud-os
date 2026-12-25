package mcp

import (
	"bud/tools"
	"charm.land/fantasy"
	"context"
	"testing"
)

func TestRegistryLeastPrivilege(t *testing.T) {
	var called []tools.Action
	exec := func(id string, a tools.Action) (string, error) { called = append(called, a); return "ok", nil }
	read := Registry(exec, false)
	if len(read) != 1 || read[0].Info().Name != "search_library" {
		t.Fatal("read-only turn exposed actuator")
	}
	byName := map[string]fantasy.AgentTool{}
	for _, tool := range Registry(exec, true) {
		name := tool.Info().Name
		if byName[name] != nil || tool.Info().Parallel {
			t.Fatalf("unsafe registration %q", name)
		}
		byName[name] = tool
	}
	if len(byName) != 3 {
		t.Fatal("tool allowlist changed")
	}
	for _, c := range []struct{ name, args string }{
		{"player", `{"op":"delete"}`}, {"player", `{"op":"sleep"}`},
		{"player", `{"op":"scan"}`}, {"player", `{"op":"write_file"}`},
		{"play_match", `{}`}, {"play_match", `{"title":"content://path"}`},
		{"search_library", `{"op":"next"}`}, {"search_library", `{"url":"http://localhost"}`},
	} {
		r, e := byName[c.name].Run(context.Background(), fantasy.ToolCall{Name: c.name, ID: "1", Input: c.args})
		if len(called) != 0 || e == nil && !r.IsError {
			t.Fatalf("accepted %+v", c)
		}
	}
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	byName["player"].Run(ctx, fantasy.ToolCall{Name: "player", ID: "2", Input: `{"op":"next"}`})
	if len(called) != 0 {
		t.Fatal("canceled action")
	}
}

func TestVolumeScope(t *testing.T) {
	called := 0
	exec := func(id string, a tools.Action) (string, error) {
		if a.Op != "volume" || a.Target != "voice" || a.Percent == nil || *a.Percent != 30 {
			t.Fatal(a)
		}
		called++
		return "volume:30", nil
	}
	registered := ForPrompt(exec, "把朗读音量调到百分之三十", false)
	if len(registered) != 1 || registered[0].Info().Name != "volume" {
		t.Fatal("expected only volume")
	}
	for _, args := range []string{
		`{"target":"voice","change":"set","percent":99}`,
		`{"target":"media","change":"set","percent":30}`,
		`{"target":"voice","change":"set"}`,
		`{"target":"voice","change":"up"}`,
		`{"target":"voice","change":"set","percent":30,"url":"invalid"}`,
	} {
		registered[0].Run(context.Background(), fantasy.ToolCall{ID: "1", Name: "volume", Input: args})
		if called != 0 {
			t.Fatal("wrong scope", args)
		}
	}
	registered[0].Run(context.Background(), fantasy.ToolCall{ID: "2", Name: "volume", Input: `{"target":"voice","change":"set","percent":30}`})
	if called != 1 {
		t.Fatal("missing authorized call")
	}
	for _, s := range []string{"下一首", "不要调音量", "音量是什么", "小狗怎么叫？"} {
		for _, tool := range ForPrompt(exec, s, false) {
			if tool.Info().Name == "volume" {
				t.Fatal("volume exposed on unrelated turn", s)
			}
		}
	}
}
