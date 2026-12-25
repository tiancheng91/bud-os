package learning

import (
	"context"
	"errors"
	"reflect"
	"strings"
	"testing"
)

type arranger func(context.Context, string) (string, error)

func (a arranger) Arrange(ctx context.Context, in string) (string, error) { return a(ctx, in) }

func TestLessonSchedule(t *testing.T) {
	r := Request{Months: 8, Enabled: []string{"sounds", "vocabulary", "storybook"}, Topic: "duck", Today: 21004, LastDay: map[string]int64{"duck": 21003}}
	ctx := context.Background()
	offline := Build(ctx, r, 5, nil)
	calls := 0
	plan := Build(ctx, r, 5, arranger(func(_ context.Context, menu string) (string, error) {
		calls++
		if strings.Contains(menu, "2100") || strings.Contains(menu, "嘎嘎") || !strings.Contains(menu, "不满1岁") || strings.Contains(menu, "english") {
			t.Fatal(menu)
		}
		return `[["0","vocabulary","sounds","storybook"]]`, nil
	}))
	if calls != 1 || !plan.AI || len(plan.Steps) != 3 || plan.Steps[0] != offline.Steps[1] {
		t.Fatal(plan)
	}
	for _, s := range []string{"", "[]", "plain text", `[["0","sounds","english"]]`, `[["0","sounds","sounds"]]`, `[["9","sounds","vocabulary"]]`, `[["0","sounds"],["0","storybook"]]`, `[["0","sounds","open_mic"]]`, `[["0","sounds","讲一段别的内容"]]`, strings.Repeat(" ", 2049)} {
		got := Build(ctx, r, 5, arranger(func(context.Context, string) (string, error) { return s, nil }))
		if !reflect.DeepEqual(got, offline) {
			t.Fatal(s, got)
		}
	}
	got := Build(ctx, r, 5, arranger(func(context.Context, string) (string, error) { return "", errors.New("offline") }))
	if !reflect.DeepEqual(got, offline) {
		t.Fatal(got)
	}
	r.Enabled = []string{"sounds"}
	if p := Build(ctx, r, 5, arranger(func(context.Context, string) (string, error) { t.Fatal("unexpected cloud call"); return "", nil })); len(p.Steps) != 1 {
		t.Fatal(p)
	}
}
