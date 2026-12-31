package mcp

import (
	"context"
	"errors"
	"strings"
	"testing"

	"bud/skills"
	"bud/tools"
	"charm.land/fantasy"
)

func TestTurnScope(t *testing.T) {
	for _, c := range []struct {
		q     string
		names string
	}{
		{"关闭儿歌", "search_library"},
		{"不要停", "search_library"},
		{"播放儿歌", "search_library,player,play_match"},
		{"把音量调到百分之三十", "volume"},
	} {
		var names []string
		for _, tool := range ForPrompt(nil, c.q, false) {
			names = append(names, tool.Info().Name)
		}
		if strings.Join(names, ",") != c.names {
			t.Errorf("%s: %v", c.q, names)
		}
	}
}

func TestSkillDispatch(t *testing.T) {
	enabled, _ := skills.New("", "reminder,clock,calculator,storybook")
	disabled, _ := skills.New("", "")
	for _, c := range []struct {
		q, tool, args, op string
	}{
		{"十分钟后提醒我讲个森林故事", "reminder", "{}", "reminder_set"},
		{"还有哪些提醒", "", "", "reminder_list"},
		{"取消提醒", "", "", "reminder_cancel"},
		{"现在几点", "", "", "time_now"},
		{"给我讲个故事", "storybook", `{"topic":"自动"}`, "cloud_story"},
		{"我想听一个小鸭子第一次坐火车的睡前故事", "storybook", `{"topic":"小鸭子第一次坐火车，睡前"}`, "cloud_story"},
		{"讲个森林故事", "storybook", `{"topic":"森林"}`, "cloud_story"},
		{"三只小鸭又来两只一共几只", "calculator", `{"expression":"3+2"}`, ""},
	} {
		t.Run(c.q, func(t *testing.T) {
			var selected, executed []string
			decide := func(ctx context.Context, _ string, tool fantasy.AgentTool) error {
				selected = append(selected, tool.Info().Name)
				_, err := tool.Run(ctx, fantasy.ToolCall{Name: c.tool, Input: c.args})
				return err
			}
			exec := func(_ string, a tools.Action) (string, error) { executed = append(executed, a.Op); return "ok", nil }
			if _, matched, err := Utilities(context.Background(), disabled, c.q, decide, exec); !matched || err != nil || len(selected)+len(executed) != 0 {
				t.Fatal("disabled skill reached model or device")
			}
			reply, matched, err := Utilities(context.Background(), enabled, c.q, decide, exec)
			if !matched || err != nil || strings.Join(selected, ",") != c.tool || strings.Join(executed, ",") != c.op || reply == "" {
				t.Fatal(reply, matched, err, selected, executed)
			}
		})
	}
	for _, q := range []string{"播放本地故事书", "播放故事", "播放小鸭子讲故事", "放个故事", "为什么天气会变冷", "调一下音量还剩多少", "放儿歌"} {
		if _, matched, _ := Utilities(context.Background(), enabled, q, nil, nil); matched {
			t.Errorf("unexpected skill for %s", q)
		}
	}
}

func TestDecisionCanOnlyCommitOnce(t *testing.T) {
	p, _ := skills.New("", "reminder")
	for _, mode := range []string{"missing", "duplicate", "failed", "cancelled"} {
		t.Run(mode, func(t *testing.T) {
			ctx, cancel := context.WithCancel(context.Background())
			defer cancel()
			decide := func(ctx context.Context, _ string, tool fantasy.AgentTool) error {
				if mode == "missing" {
					return nil
				}
				input := "{}"
				if tool.Info().Name == ControlName {
					input = `{"action":"stop"}`
				}
				if tool.Info().Name == "play_match" {
					input = `{"category":"kids"}`
				}
				call := fantasy.ToolCall{Name: tool.Info().Name, Input: input}
				if result, err := tool.Run(ctx, call); err != nil || result.IsError {
					t.Fatal(result, err)
				}
				switch mode {
				case "duplicate":
					_, _ = tool.Run(ctx, call)
				case "failed":
					return errors.New("incomplete stream")
				case "cancelled":
					cancel()
				}
				return nil
			}
			_, matched, _ := Utilities(ctx, p, "十分钟后提醒我喝水", decide, func(string, tools.Action) (string, error) { t.Fatal("unexpected action"); return "", nil })
			if !matched {
				t.Fatal("reminder fell through")
			}
			if op, _ := Control(ctx, "退出播放", decide); op != "" {
				t.Fatal(op)
			}
			if a, _ := Pick(ctx, "来点儿歌", decide); a.Valid() {
				t.Fatal(a)
			}
		})
	}
}

func TestControlVeto(t *testing.T) {
	for _, q := range []string{"我想睡觉了", "别放音乐了，换个故事", "停止播放音乐再换儿歌", "关掉音乐再放故事", "不要停音乐", "别暂停", "不要再换歌了", "不要停止播放", "播放《安静》", "如果我说暂停", "先关掉再换下一首", "什么时候休眠", "妈妈说停止播放"} {
		if ControlCandidate(q) {
			t.Error(q)
		}
	}
}
