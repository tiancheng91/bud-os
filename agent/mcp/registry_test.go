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
