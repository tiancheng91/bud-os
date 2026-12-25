// Package mcp registers in-process Fantasy tools. All tool choices are static:
// a general chat turn gets read-only search plus explicitly allowed controls,
// while a skill decision gets exactly one tool and no general chat tools.
package mcp

import (
	"context"

	"bud/mcp/calculator"
	"bud/mcp/clock"
	"bud/mcp/internal/bridge"
	"bud/mcp/pause_media"
	"bud/mcp/play_match"
	"bud/mcp/player"
	"bud/mcp/reminder"
	"bud/mcp/search_library"
	"bud/mcp/storybook"
	"bud/mcp/volume"
	"bud/mcp/weather"
	"bud/skills"
	"bud/tools"
	"charm.land/fantasy"
)

func Registry(exec bridge.Execute, allowPlayback bool) []fantasy.AgentTool {
	registered := []fantasy.AgentTool{search_library.New(exec)}
	if allowPlayback {
		registered = append(registered, player.New(exec), play_match.New(exec))
	}
	return registered
}

func ForPrompt(exec bridge.Execute, prompt string, diagnostic bool) []fantasy.AgentTool {
	return ForTurn(exec, prompt, diagnostic, false)
}

// ForTurn confines volume to the requested change. Pause is only available
// for current playback when no other actuator has been offered.
func ForTurn(exec bridge.Execute, prompt string, diagnostic, canPause bool) []fantasy.AgentTool {
	a, blocked := tools.Rule(prompt)
	if !blocked && a.Op == volume.Name && a.Valid() {
		return []fantasy.AgentTool{volume.New(exec, a)}
	}
	allowPlayback := diagnostic || tools.PlaybackRequest(prompt)
	registered := Registry(exec, allowPlayback)
	if !allowPlayback && canPause && tools.MayOfferPause(prompt) {
		registered = append(registered, pause_media.New(exec))
	}
	return registered
}

// Utilities runs before media selection. Order matters: a reminder can mention
// a story or a calculation without authorizing that second action.
func Utilities(ctx context.Context, p skills.Profile, q string, decide choose, exec bridge.Execute) (string, bool, error) {
	const off = "这项功能还没开，可以请家长在陪伴与技能里打开。"
	run := func(name string, a tools.Action) (string, bool, error) {
		if err := ctx.Err(); err != nil {
			return "", true, err
		}
		r, err := exec(name, a)
		return r, true, err
	}
	var d decision
	var tool fantasy.AgentTool
	a, hint, isReminder := reminder.Parse(q)
	clockOp := clock.Match(q)
	switch {
	case isReminder:
		if !p.Enabled(reminder.Name) {
			return off, true, nil
		}
		if hint != "" {
			return hint, true, nil
		}
		if a.Op != "reminder_set" {
			return run(reminder.Name, a)
		}
		tool = reminder.New(a, d.stage)
	case clockOp != "":
		if !p.Enabled(clock.Name) {
			return off, true, nil
		}
		return run(clock.Name, tools.Action{Op: clockOp})
	case storybook.Match(q):
		if !p.Enabled(storybook.Name) {
			return "请家长先开启芽芽讲故事。", true, nil
		}
		tool = storybook.New(d.stage)
	case calculator.Requested(q):
		if !p.Enabled(calculator.Name) {
			return off, true, nil
		}
		tool = calculator.New(d.respond)
	case weather.Match(q):
		return weather.Unavailable, true, nil
	default:
		return "", false, nil
	}
	action, answer, err := d.resolve(ctx, q, decide, tool)
	if err != nil || answer != "" {
		return answer, true, err
	}
	if !action.Valid() {
		return "这次没有执行，我们可以问问身边的大人。", true, nil
	}
	return run(tool.Info().Name, action)
}

func SelectMusic(q string, a tools.Action) bool { return play_match.NeedsSelection(q, a) }

func Pick(ctx context.Context, q string, decide choose) (tools.Action, error) {
	var d decision
	action, _, err := d.resolve(ctx, q, decide, play_match.New(d.stage))
	return action, err
}
