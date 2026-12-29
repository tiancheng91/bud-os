package reminder

import (
	"bud/tools"
	"fmt"
	"strconv"
	"strings"
	"time"
)

type Task struct {
	ID   string `json:"id"`
	Due  int64  `json:"due"`
	Note string `json:"note"`
}

// Plan is a pure decision. The host commits its effect before acknowledging.
type Plan struct {
	Due    int64  `json:"due,omitempty"`
	Cancel string `json:"cancel,omitempty"`
	Reply  string `json:"reply"`
}

func dueTime(a tools.Action, now time.Time) time.Time {
	if a.Seconds != 0 {
		return now.Add(time.Duration(a.Seconds) * time.Second)
	}
	// Valid already checked the day prefix and HH:mm range.
	day, hm, _ := strings.Cut(a.At, "/")
	hour, _ := strconv.Atoi(hm[:2])
	minute, _ := strconv.Atoi(hm[3:])
	year, month, d := now.Date()
	if day == "tomorrow" {
		d++
	}
	at := time.Date(year, month, d, hour, minute, 0, 0, now.Location())
	if day == "next" && !at.After(now) {
		at = at.AddDate(0, 0, 1)
	}
	if at.Hour() != hour || at.Minute() != minute {
		return time.Time{}
	}
	return at
}

func Decide(a tools.Action, items []Task, now time.Time) Plan {
	if !a.Valid() {
		return Plan{Reply: "没听清，请再说一次。"}
	}
	switch a.Op {
	case "reminder_list":
		if len(items) == 0 {
			return Plan{Reply: "现在还没有提醒哦。"}
		}
		next := items[0]
		for _, item := range items[1:] {
			if item.Due < next.Due {
				next = item
			}
		}
		if next.Note == "" {
			next.Note = "倒计时"
		}
		left := max(int64(0), (next.Due-now.UnixMilli()+999)/1000)
		remain := fmt.Sprintf("%d秒", left)
		if left >= 60 {
			remain = fmt.Sprintf("%d分%d秒", left/60, left%60)
		}
		reply := fmt.Sprintf("有%d个提醒，最近的%s还有%s。", len(items), next.Note, remain)
		if len(reply) > tools.MaxReceiptBytes {
			reply = fmt.Sprintf("有%d个提醒，最近一条还有%s。", len(items), remain)
		}
		return Plan{Reply: reply}
	case "reminder_cancel":
		id := ""
		for _, item := range items {
			if a.Note != "" && item.Note != a.Note {
				continue
			}
			if id != "" {
				return Plan{Reply: "有好几个提醒，请家长在定时提醒里选择。"}
			}
			id = item.ID
		}
		if id == "" {
			return Plan{Reply: "这个提醒我还没找到呢。"}
		}
		return Plan{Cancel: id, Reply: "取消啦。"}
	case "reminder_set":
		due := dueTime(a, now)
		if due.Sub(now) < 10*time.Second {
			return Plan{Reply: "请选十秒以后的有效时间。"}
		}
		for _, item := range items {
			if delta := item.Due - due.UnixMilli(); item.Note == a.Note && delta > -5000 && delta < 5000 {
				return Plan{Reply: "已经有这个提醒啦。"}
			}
		}
		if len(items) >= 5 {
			return Plan{Reply: "已经有五个提醒啦。"}
		}
		return Plan{Due: due.UnixMilli(), Reply: "记好啦。"}
	}
	return Plan{Reply: "暂时无法设置提醒。"}
}
