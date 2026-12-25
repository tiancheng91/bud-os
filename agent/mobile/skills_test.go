package mobile

import (
	"bud/tools"
	"strings"
	"testing"
)

func TestSkills(t *testing.T) {
	a, s := setup(t)
	for _, bad := range []string{"2020-01-01", "9个月", "override"} {
		if a.SetSkills(bad, "why") == nil {
			t.Fatal("raw data accepted")
		}
	}
	check(t, a.SetSkills("baby", "calculator,clock,reminder,why"))
	for i, c := range [][2]string{{"十分钟后提醒我，喝水。", "seconds:600"}, {"提醒我明天下午三点半看书", "tomorrow/15:30"}, {"倒计时三分钟", "seconds:180"}, {"还有哪些提醒", "reminder_list"}, {"取消喝水提醒", "reminder_cancel"}, {"现在几点了", "time_now"}, {"今天星期几", "date_now"}, {"一加二乘三等于几", "等于7"}, {"三点五乘以二", "等于7"}, {"1/0", "算不了"}, {"讲个月亮的故事", "开启芽芽讲故事"}, {"今天天气怎么样", "暂时查不到天气"}} {
		id := int64(i + 1)
		check(t, a.StartTurn(id))
		check(t, a.SubmitText(id, c[0]))
		got := collect(t, a, s, id)
		if !strings.Contains(got, c[1]) || strings.Count(got, "command=") > 1 {
			t.Fatalf("%s => %s", c[0], got)
		}
	}
	if a.SetSkills("older", "") == nil {
		t.Fatal("mutated live engine")
	}
}
func TestNoUnapprovedReminder(t *testing.T) {
	for _, q := range []string{"十分钟后提醒我喝水", "取消倒计时", "还有哪些提醒"} {
		a, s := setup(t)
		check(t, a.StartTurn(1))
		check(t, a.SubmitText(1, q))
		got := collect(t, a, s, 1)
		if strings.Contains(got, "command=") || !strings.Contains(got, "还没开") {
			t.Fatal(got)
		}
	}
}

func TestReminderPlanAcrossMobileBoundary(t *testing.T) {
	for _, zone := range []string{"Asia/Shanghai", "unknown"} {
		result, err := PlanReminder(`{"op":"reminder_set","at":"today/09:00","note":"喝水"}`, "[]", zone, 28800, 0)
		if err != nil || !strings.Contains(result, `"due":3600000`) {
			t.Fatal(zone, result, err)
		}
	}
}

func TestLongReminderReceipt(t *testing.T) {
	note := strings.Repeat("小朋友", 224)
	task := `{"id":"task","note":"` + note + `","due":61000}`
	result, err := PlanReminder(`{"op":"reminder_list"}`, "["+strings.Repeat(task+",", 4)+task+"]", "UTC", 0, 1000)
	check(t, err)
	if len(result) > tools.MaxReceiptBytes || !strings.Contains(result, "有5个提醒") || !strings.Contains(result, "还有1分") || strings.Contains(result, "小朋友") {
		t.Fatal(result)
	}
	result, err = PlanReminder(`{"op":"reminder_cancel","note":"`+note+`"}`, "["+task+"]", "UTC", 0, 1000)
	check(t, err)
	if !strings.Contains(result, `"cancel":"task"`) {
		t.Fatal("long reminder cannot be canceled")
	}
}
