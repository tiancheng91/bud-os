package learning

import (
	"bud/storage"
	"database/sql"
	"errors"
	"strings"
	"unicode"
)

// Journal persists only completed local activities, never recognition results.
type Journal struct{ *sql.DB }

type Entry struct {
	Day    int64  `json:"day"`
	Topic  string `json:"topic"`
	Skill  string `json:"skill"`
	Line   string `json:"line"`
	Manual bool   `json:"manual"`
	Count  int    `json:"count"`
}

func OpenJournal(path string) (*Journal, error) {
	db, err := storage.Open(path, `CREATE TABLE IF NOT EXISTS journal(
 day INTEGER NOT NULL,topic TEXT NOT NULL,skill TEXT NOT NULL,line TEXT NOT NULL,
 manual INTEGER NOT NULL,plays INTEGER NOT NULL,PRIMARY KEY(day,topic,skill,line,manual))`)
	if err != nil {
		return nil, err
	}
	return &Journal{db}, nil
}

func (j *Journal) Record(e Entry) error {
	if e.Skill == "nursery" && !e.Manual {
		e.Topic = ""
		title := []rune(strings.TrimSpace(e.Line))
		e.Line = string(title[:min(64, len(title))])
	} else if !bundled(e) {
		return errors.New("unknown activity")
	}
	if e.Day <= 0 || e.Line == "" || strings.IndexFunc(e.Line, unicode.IsControl) >= 0 {
		return errors.New("invalid record")
	}
	tx, err := j.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err = tx.Exec("DELETE FROM journal WHERE day<?", e.Day-29); err != nil {
		return err
	}
	_, err = tx.Exec(`INSERT INTO journal(day,topic,skill,line,manual,plays) VALUES(?,?,?,?,?,1)
 ON CONFLICT(day,topic,skill,line,manual) DO UPDATE SET plays=plays+1`, e.Day, e.Topic, e.Skill, e.Line, e.Manual)
	if err != nil {
		return err
	}
	return tx.Commit()
}

// Only known phrases may be recorded. Raw user input is never an activity.
func bundled(e Entry) bool {
	if e.Topic == "family" {
		return familyTitles[e.Skill+"|"+e.Line]
	}
	if e.Skill == "nursery" {
		return false
	}
	for _, m := range []int{8, 12, 18, 24, 36} {
		for seed := range 2 {
			a := Plan(Request{Months: m, Topic: e.Topic, Enabled: []string{e.Skill}, Seed: int64(seed)})
			if len(a) == 1 && a[0].Text == e.Line {
				return true
			}
		}
	}
	return false
}

func (j *Journal) LastDay(today int64) (map[string]int64, error) {
	rows, err := j.Query("SELECT topic,max(day) FROM journal WHERE day BETWEEN ? AND ? AND topic<>'' GROUP BY topic", today-29, today)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	result := make(map[string]int64)
	for rows.Next() {
		var id string
		var d int64
		if err = rows.Scan(&id, &d); err != nil {
			return nil, err
		}
		result[id] = d
	}
	return result, rows.Err()
}

func (j *Journal) Recent(today int64) ([]Entry, error) {
	if _, err := j.Exec("DELETE FROM journal WHERE day<?", today-29); err != nil {
		return nil, err
	}
	rows, err := j.Query("SELECT day,topic,skill,line,manual,plays FROM journal WHERE day<=? ORDER BY day DESC,rowid DESC", today)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	result := []Entry{}
	for rows.Next() {
		var e Entry
		if err = rows.Scan(&e.Day, &e.Topic, &e.Skill, &e.Line, &e.Manual, &e.Count); err != nil {
			return nil, err
		}
		result = append(result, e)
	}
	return result, rows.Err()
}

// Only curated titles, never the caregiver prompt or a recording.
var familyTitles = map[string]bool{
	"babble|一起玩吧": true,
	"babble|今天的天气": true,
	"babble|你在看什么": true,
	"babble|你看到啦": true,
	"babble|叫叫小名": true,
	"babble|听到你啦": true,
	"babble|咿呀轮流说": true,
	"babble|学个表情": true,
	"babble|小手挥一挥": true,
	"babble|小手藏哪儿啦": true,
	"babble|小球讲故事": true,
	"babble|小鸟想去哪": true,
	"babble|我会求助": true,
	"babble|我来学你": true,
	"babble|扩展活动": true,
	"babble|换个结尾": true,
	"babble|早安呀": true,
	"babble|杯子在哪里": true,
	"babble|玩偶起床": true,
	"babble|球滚过来": true,
	"babble|穿袖子啦": true,
	"babble|给玩偶喂饭": true,
	"babble|跟着宝宝说": true,
	"word|圆形": true,
	"word|三角形": true,
	"word|正方形": true,
	"math|一人一个": true,
	"math|两种分法": true,
	"math|分给小鸟": true,
	"math|变个样子": true,
	"math|扩展活动": true,
	"math|搭积木": true,
	"math|数苹果": true,
	"math|核对数量": true,
	"math|给大家准备水果": true,
	"math|野餐分苹果": true,
	"sounds|一前一后": true,
	"sounds|一声一停": true,
	"sounds|你来指挥": true,
	"sounds|听一声，等一等": true,
	"sounds|听声音编故事": true,
	"sounds|听节奏换动作": true,
	"sounds|声音在哪里": true,
	"sounds|扩展活动": true,
	"sounds|拍拍停停": true,
	"sounds|拍拍和停停": true,
	"sounds|拍拍接龙": true,
	"sounds|轻轻哼": true,
	"vocabulary|一推就跑啦": true,
	"vocabulary|从篮子里拿出来": true,
	"vocabulary|出门之前": true,
	"vocabulary|小手碰一碰": true,
	"vocabulary|小球还在吗": true,
	"vocabulary|小鞋回家": true,
	"vocabulary|扩展活动": true,
	"vocabulary|找找圆形": true,
	"vocabulary|搭桥": true,
	"vocabulary|摸一摸": true,
	"vocabulary|摸摸哪边软": true,
	"vocabulary|整理书包": true,
	"vocabulary|玩具回家": true,
	"vocabulary|看看家人的脸": true,
	"vocabulary|袜子找朋友": true,
	"vocabulary|装进去拿出来": true,
	"vocabulary|轮流搭房子": true,
	"vocabulary|软球慢慢走": true,
	"vocabulary|软硬分家": true,
	"vocabulary|送杯子": true,
	"word|小猫": true,
	"word|山峰": true,
	"word|扩展活动": true,
	"word|日出": true,
	"word|早上好": true,
	"word|月亮": true,
	"word|水滴": true,
	"word|猜一猜": true,
	"word|皮球": true,
	"word|看图讲一讲": true,
	"word|苹果": true,
	"word|讲给家人听": true,
	"word|读一句": true,
	"babble|伸手抱抱": true,
	"babble|咿呀小对话": true,
	"babble|还要玩吗": true,
	"babble|见到家人啦": true,
	"babble|再见小手": true,
	"vocabulary|翻一页": true,
	"vocabulary|镜子里的笑脸": true,
	"vocabulary|两只袜子": true,
	"vocabulary|选一个玩具": true,
	"vocabulary|我的鼻子": true,
	"sounds|听听家里的声音": true,
	"sounds|小鼓响了": true,
	"babble|换好啦": true,
	"babble|小手张开了": true,
	"babble|慢慢说名字": true,
	"babble|伸个懒腰": true,
	"vocabulary|这是谁的手": true,
	"sounds|听听我的声音": true,
	"babble|小嘴圆圆": true,
	"babble|笑声也能学": true,
	"babble|抬脚啦": true,
	"babble|手心见面": true,
	"vocabulary|布书上的脸": true,
	"sounds|长长短短": true,
	"babble|电话响啦": true,
	"babble|再来一次": true,
	"vocabulary|帽子戴哪儿": true,
	"vocabulary|翻到喜欢的一页": true,
	"sounds|大步小步": true,
	"babble|多说一个词": true,
	"babble|玩偶要睡啦": true,
	"vocabulary|大杯小杯": true,
	"vocabulary|擦擦桌子": true,
	"sounds|雨点落下来": true,
	"babble|我想自己来": true,
	"babble|小熊不开心": true,
	"vocabulary|谁藏起来了": true,
	"sounds|谁在敲门": true,
	"math|给我一个": true,
	"babble|换个说法": true,
	"babble|先后顺序": true,
	"vocabulary|换个分法": true,
	"sounds|听声猜动作": true,
	"math|再添一块": true,
	"word|太阳": true,
	"babble|说清楚位置": true,
	"babble|听两种想法": true,
	"vocabulary|影子变一变": true,
	"sounds|反着做": true,
	"math|还差几个": true,
	"babble|换个角度": true,
	"babble|把规则讲清楚": true,
	"vocabulary|纸桥试一试": true,
	"sounds|听出不同": true,
	"math|倒着想": true,
	"word|太阳出来了": true,
	"babble|没听懂怎么办": true,
	"babble|我不同意": true,
	"vocabulary|哪里说错了": true,
	"vocabulary|安排早晨": true,
	"sounds|传话游戏": true,
	"math|检查答案": true,
	"word|给句子添细节": true,
}
