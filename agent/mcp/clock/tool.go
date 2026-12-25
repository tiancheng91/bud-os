// Package clock leaves time zone and date selection to the Android host.
package clock

import "strings"

const Name = "clock"

func Match(s string) string {
	switch strings.Trim(s, " ，。！？!?啊呢呀") {
	case "几点了", "现在几点", "现在几点了", "现在是什么时间", "现在几点钟", "现在几点钟了", "报时", "几点":
		return "time_now"
	case "今天几号", "今天几月几号", "今天是几月几号", "今天星期几", "今天是星期几", "今天周几", "今天是周几", "今天几月几日":
		return "date_now"
	}
	return ""
}
