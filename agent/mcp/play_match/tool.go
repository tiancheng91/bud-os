// Package play_match requests playback using non-empty local selectors.
package play_match

import (
	"bud/mcp/internal/bridge"
	"bud/tools"
	"charm.land/fantasy"
	"context"
	_ "embed"
	"regexp"
)

const Name = "play_match"

var selection = regexp.MustCompile("来(点|首|一首|一些)|换(成|点|首)|播(点|一首)|听(点|首|一首)|帮我找.{0,8}(歌|音乐)")

// NeedsSelection leaves an exact favorites request on the local path.
func NeedsSelection(q string, a tools.Action) bool {
	if a.Op == Name {
		return a != (tools.Action{Op: Name, Favorite: true})
	}
	return a.Op == "" && selection.MatchString(q) && tools.MayOfferSelection(q)
}

//go:embed prompt.txt
var prompt string

func New(exec bridge.Execute) fantasy.AgentTool {
	return fantasy.NewAgentTool(Name, prompt, func(ctx context.Context, q bridge.Filter, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
		return bridge.Run(ctx, call, q, q.Action(Name), exec)
	})
}
