package mcp

import (
	"bud/mcp/calculator"
	"bud/mcp/clock"
	"bud/mcp/play_match"
	"bud/mcp/reminder"
	"bud/mcp/storybook"
	"bud/skills"
	"bud/tools"
	"charm.land/fantasy"
	"context"
	"regexp"
	"strings"
	"sync"
)

var storyRequest = regexp.MustCompile("(云故事|故事书|编.{0,6}故事|讲.{0,10}(月亮|森林|大海).{0,4}故事|听.{0,10}(月亮|森林|大海).{0,4}故事)")
var mathRequest = regexp.MustCompile("算一下|算一算|等于几|等于多少|一共.{0,4}(多少|几)|还剩(多少|几个)|乘以|除以")

type choose func(context.Context, string, fantasy.AgentTool) error

// Each decision gets exactly one scoped tool. Stage the intent first and only
// commit one validated effect after the entire model call succeeds.
func Utilities(ctx context.Context, p skills.Profile, q string, decide choose, exec func(string, tools.Action) (string, error)) (string, bool, error) {
	const off = "这项功能还没开，可以请家长在陪伴与技能里打开。"
	var tool fantasy.AgentTool
	var action tools.Action
	var answer string
	var mu sync.Mutex
	count := 0
	stage := func(_ string, a tools.Action) (string, error) {
		mu.Lock()
		defer mu.Unlock()
		count++
		action = a
		return "已选择", nil
	}
	if a, hint, matched := reminder.Parse(q); matched {
		if !p.Enabled(reminder.Name) {
			return off, true, nil
		}
		if hint != "" {
			return hint, true, nil
		}
		if a.Op != "reminder_set" {
			r, e := exec(reminder.Name, a)
			return r, true, e
		}
		tool = reminder.New(a, stage)
	} else if op := clock.Match(q); op != "" {
		if !p.Enabled("clock") {
			return off, true, nil
		}
		r, e := exec("clock", tools.Action{Op: op})
		return r, true, e
	} else if storyRequest.MatchString(q) && !strings.Contains(q, "本地") {
		if !p.Enabled(storybook.Name) {
			return "请家长先开启云故事。", true, nil
		}
		tool = storybook.New(stage)
	} else if calculator.Match(q) || mathRequest.MatchString(q) && !strings.Contains(q, "音量") {
		if !p.Enabled(calculator.Name) {
			return off, true, nil
		}
		tool = calculator.New(func(s string) { mu.Lock(); defer mu.Unlock(); count++; answer = s })
	} else if strings.Contains(q, "天气") && !strings.Contains(q, "为什么") && !tools.PlaybackRequest(q) {
		return "暂时查不到天气。", true, nil
	}
	if tool == nil {
		return "", false, nil
	}
	if err := decide(ctx, q, tool); err != nil {
		return "", true, err
	}
	if count != 1 || ctx.Err() != nil {
		return "这次没有执行，我们可以问问身边的大人。", true, ctx.Err()
	}
	if answer != "" {
		return answer, true, nil
	}
	r, e := exec(tool.Info().Name, action)
	return r, true, e
}

var selection = regexp.MustCompile("来(点|首|一首|一些)|换(成|点|首)|播(点|一首)|听(点|首|一首)|帮我找.{0,8}(歌|音乐)")

func SelectMusic(q string, a tools.Action) bool {
	if a.Op == "play_match" {
		return a != (tools.Action{Op: "play_match", Favorite: true})
	}
	return a.Op == "" && selection.MatchString(q) && tools.MayOfferPause(q)
}
func Pick(ctx context.Context, q string, decide choose) (tools.Action, error) {
	var pick tools.Action
	n := 0
	var mu sync.Mutex
	err := decide(ctx, q, play_match.New(func(_ string, a tools.Action) (string, error) {
		mu.Lock()
		defer mu.Unlock()
		pick = a
		n++
		return "已选择", nil
	}))
	if err != nil || ctx.Err() != nil || n != 1 {
		return tools.Action{}, err
	}
	return pick, nil
}
