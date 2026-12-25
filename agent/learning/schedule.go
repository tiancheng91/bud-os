package learning

import (
	"context"
	"encoding/json"
	"fmt"
	"strings"
)

// Planner receives a small menu, not the journal, database, or a device handle.
type Planner interface {
	Arrange(context.Context, string) (string, error)
}

type Schedule struct {
	Steps []Activity `json:"steps"`
	AI    bool       `json:"ai"`
}

func Build(ctx context.Context, r Request, minutes int, p Planner) Schedule {
	// Choose familiar and fresh subjects on-device. Only the names are needed
	// to arrange a session. Never send dates, counts, order of use or transcripts.
	var groups [][]Activity
	for i := 0; i < 4; i++ {
		steps := Plan(r)
		if len(steps) == 0 {
			break
		}
		groups = append(groups, steps)
		if r.Topic != "" && (len(steps) == 1 || len(groups) == 2) {
			break
		}
		r.Previous = steps[0].Topic
		r.Seed++
	}
	local := Schedule{Steps: []Activity{}}
	for _, group := range groups {
		local.Steps = append(local.Steps, group...)
	}
	if p == nil || len(groups) == 0 || len(local.Steps) < 2 {
		return local
	}
	age := "3岁以上"
	switch {
	case r.Months < 12:
		age = "不满1岁"
	case r.Months < 24:
		age = "1到2岁"
	case r.Months < 36:
		age = "2到3岁"
	}
	var menu []string
	for i, g := range groups {
		var skills []string
		for _, a := range g {
			skills = append(skills, a.Skill)
		}
		for _, c := range cards {
			if c.id == g[0].Topic {
				menu = append(menu, fmt.Sprintf("%d %s %s", i, c.word, strings.Join(skills, ",")))
				break
			}
		}
	}
	raw, err := p.Arrange(ctx, fmt.Sprintf("年龄段%s，最多%d分钟。可选活动组：\n%s", age, minutes, strings.Join(menu, "\n")))
	if err != nil || len(raw) > 2048 || ctx.Err() != nil {
		return local
	}
	var order [][]string
	if json.Unmarshal([]byte(raw), &order) != nil || len(order) == 0 || len(order) > len(groups) {
		return local
	}
	chosen := Schedule{AI: true}
	seen := map[int]bool{}
	for _, row := range order {
		if len(row) < 2 || len(row[0]) != 1 {
			return local
		}
		index := int(row[0][0]) - '0'
		if index < 0 || index >= len(groups) || seen[index] {
			return local
		}
		seen[index] = true
		available := map[string]Activity{}
		for _, a := range groups[index] {
			available[a.Skill] = a
		}
		for _, key := range row[1:] {
			a, ok := available[key]
			if !ok {
				return local
			}
			chosen.Steps = append(chosen.Steps, a)
			delete(available, key)
		}
	}
	if len(chosen.Steps) < 2 {
		return local
	}
	return chosen
}
