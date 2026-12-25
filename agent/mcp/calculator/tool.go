// Package calculator evaluates a small arithmetic grammar, never code.
package calculator

import (
	"bud/mcp/number"
	"math"
	"regexp"
	"strconv"
	"strings"
	"unicode"
)

const Name = "calculator"

type parser struct {
	s   []rune
	i   int
	bad bool
}

func (p *parser) take(r rune) bool {
	if p.i < len(p.s) && p.s[p.i] == r {
		p.i++
		return true
	}
	return false
}
func (p *parser) sum() float64 {
	n := p.product()
	for !p.bad {
		if p.take('+') {
			n += p.product()
		} else if p.take('-') {
			n -= p.product()
		} else {
			break
		}
	}
	return n
}
func (p *parser) product() float64 {
	n := p.term()
	for !p.bad {
		if p.take('*') {
			n *= p.term()
		} else if p.take('/') {
			d := p.term()
			if d == 0 {
				p.bad = true
				return 0
			}
			n /= d
		} else {
			break
		}
		if math.Abs(n) > 1e12 {
			p.bad = true
		}
	}
	return n
}
func (p *parser) term() float64 {
	sign := 1.
	if p.take('-') {
		sign = -1
	}
	if p.take('(') {
		v := p.sum()
		if !p.take(')') {
			p.bad = true
		}
		return sign * v
	}
	start := p.i
	for p.i < len(p.s) && strings.ContainsRune(number.Digits, p.s[p.i]) {
		p.i++
	}
	n, ok := number.Int(string(p.s[start:p.i]))
	if !ok {
		p.bad = true
		return 0
	}
	v := float64(n)
	if p.take('.') {
		a := p.i
		f := .1
		for p.i < len(p.s) {
			d, ok := number.Int(string(p.s[p.i]))
			if !ok || d > 9 {
				break
			}
			v += float64(d) * f
			f /= 10
			p.i++
		}
		if p.i == a || p.i-a > 6 {
			p.bad = true
		}
	}
	return sign * v
}

var words = strings.NewReplacer("加上", "+", "减去", "-", "乘以", "*", "除以", "/", "加", "+", "减", "-", "乘", "*", "负", "-", "点", ".", "×", "*", "÷", "/", "（", "(", "）", ")", "＋", "+", "－", "-", " ", "")

var arithmetic = regexp.MustCompile("[" + number.Digits + "）)] *(加上?|减去?|乘以?|除以|[+*/×÷＋－-]) *[（(" + number.Digits + "负-]")

var question = regexp.MustCompile("算一下|算一算|等于几|等于多少|一共.{0,4}(多少|几)|还剩(多少|几个)|乘以|除以")

func Match(q string) bool { return arithmetic.MatchString(q) }

func Requested(q string) bool {
	return Match(q) || (!strings.Contains(q, "音量") && question.MatchString(q))
}

func Answer(q string) (string, bool) {
	s := strings.Trim(q, " ，,。！？!?")
	for _, v := range []string{"请问", "请", "帮我", "算一下", "算一算", "算算", "计算一下", "计算"} {
		s = strings.TrimPrefix(s, v)
	}
	for _, v := range []string{"呢", "呀", "啊", "等于几", "等于多少", "是多少", "是几", "得几", "多少", "等于", "="} {
		s = strings.TrimSuffix(s, v)
	}
	s = words.Replace(s)
	if len(s) > 180 || !strings.ContainsAny(s, "+-*/") {
		return "", false
	}
	for _, r := range s {
		if !strings.ContainsRune(number.Digits+"+-*/.()", r) || unicode.IsSpace(r) {
			return "", false
		}
	}
	p := parser{s: []rune(s)}
	v := p.sum()
	if p.bad || p.i != len(p.s) || math.IsNaN(v) || math.Abs(v) > 1e12 {
		return "这道题算不了，换个算式试试吧。", true
	}
	rounded := math.Round(v*1e6) / 1e6
	prefix := "等于"
	if math.Abs(rounded-v) > 1e-10 {
		prefix = "约等于"
	}
	return prefix + strconv.FormatFloat(rounded, 'f', -1, 64) + "。", true
}
