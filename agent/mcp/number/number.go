// Package number parses the bounded whole numbers used in Mandarin commands.
package number

import (
	"strconv"
	"strings"
)

const Digits = "零〇一二两三四五六七八九十百千万0123456789"

func Int(s string) (int, bool) {
	s = strings.NewReplacer("两", "二", "〇", "零").Replace(s)
	if s == "" || len([]rune(s)) > 9 {
		return 0, false
	}
	if !strings.ContainsAny(s, "十百千万") {
		var b strings.Builder
		for _, r := range s {
			i := strings.IndexRune("零一二三四五六七八九", r)
			if i >= 0 {
				b.WriteByte('0' + byte(i/3))
			} else if r >= '0' && r <= '9' {
				b.WriteRune(r)
			} else {
				return 0, false
			}
		}
		n, err := strconv.Atoi(b.String())
		return n, err == nil
	}
	total, part, last, prev := 0, 0, -1, 10000
	gap := false
	for i, r := range s {
		if r == '零' {
			if last >= 0 || gap || i == 0 {
				return 0, false
			}
			gap = true
			continue
		}
		if d := strings.IndexRune("一二三四五六七八九", r); d >= 0 {
			if last >= 0 {
				return 0, false
			}
			last = d/3 + 1
			continue
		}
		unit := map[rune]int{'十': 10, '百': 100, '千': 1000, '万': 10000}[r]
		if unit == 10000 && total == 0 {
			if last > 0 {
				part += last
			}
			if part == 0 || gap && last < 0 {
				return 0, false
			}
			total = part * unit
			part, last, prev, gap = 0, -1, unit, false
			continue
		}
		if i == 0 && r == '十' {
			last = 1
		}
		if unit == 0 || unit >= prev || last < 1 {
			return 0, false
		}
		part += last * unit
		last = -1
		prev = unit
		gap = false
	}
	if last > 0 {
		if prev > 10 && !gap {
			return 0, false
		}
		part += last
	} else if gap {
		return 0, false
	}
	return total + part, true
}
