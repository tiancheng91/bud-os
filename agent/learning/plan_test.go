package learning

import (
	"reflect"
	"strings"
	"testing"
	"unicode/utf8"
)

func TestLessonPlan(t *testing.T) {
	for _, months := range []int{0, 8, 9, 11, 12, 17, 18, 23, 24, 35, 36, 60} {
		c := ForAge(months)
		if len(c.Skills) != 7 || len(c.Topics) != 16 {
			t.Fatal(c)
		}
		var ids []string
		for _, skill := range c.Skills {
			want := skill.ID != "english" && (skill.ID != "speak" || months >= 12) && (skill.ID != "babble" || months < 24)
			if skill.Recommended != want {
				t.Fatalf("age %d: %v", months, skill)
			}
			ids = append(ids, skill.ID)
		}
		for _, topic := range c.Topics {
			r := Request{Months: months, Topic: topic.ID, Enabled: ids}
			first := Plan(r)
			r.Seed = 1
			second := Plan(r)
			r.Seed = 2
			if len(first) != 7 || len(second) != 7 || !reflect.DeepEqual(first, Plan(r)) || first[0].Skill != "nursery" || first[6].Skill != "storybook" {
				t.Fatal(first)
			}
			for i, a := range first {
				for _, item := range []Activity{a, second[i]} {
					if item.Topic != topic.ID || item.Skill != a.Skill || utf8.RuneCountInString(item.Text) > 90 || (item.Text == "") != (item.Skill == "nursery") {
						t.Fatal(item)
					}
				}
				if a.Skill != "nursery" && a.Text == second[i].Text {
					t.Fatal(a)
				}
				one := r
				one.Enabled = []string{a.Skill, "invalid"}
				if !reflect.DeepEqual(Plan(one), []Activity{a}) {
					t.Fatal(one)
				}
			}
		}
	}
	for m, v := range map[int]string{8: "鸭鸭", 12: "小鸭游", 18: "小鸭游", 24: "小鸭游过小桥", 36: "我想"} {
		r := Request{Months: m, Enabled: []string{"speak"}, Topic: "duck"}
		if !strings.Contains(Plan(r)[0].Text, v) {
			t.Fatal(m, Plan(r))
		}
	}
}

func TestLessonReview(t *testing.T) {
	r := Request{Months: 8, Enabled: []string{"sounds"}, Today: 100, LastDay: map[string]int64{"duck": 100, "cat": 99, "car": 95, "ball": 72}}
	var recent, older int
	for i := range 2000 {
		r.Seed = int64(i)
		switch Plan(r)[0].Topic {
		case "duck", "cat":
			recent++
		case "ball", "car":
			older++
		}
	}
	if recent < 900 || recent > 1100 || older < 500 || older > 700 {
		t.Fatal(recent, older)
	}
	for _, c := range cards {
		r.LastDay[c.id] = 100
	}
	for i := range 100 {
		r.Seed = int64(i)
		a := Plan(r)[0]
		if a.Topic == r.Previous {
			t.Fatal("immediate repeat", a)
		}
		r.Previous = a.Topic
	}
	r.Topic = "bad"
	if len(Plan(r)) != 0 {
		t.Fatal("unknown topic")
	}
}
