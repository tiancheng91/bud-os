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
		skill, ok := familyTitles[e.Line]
		return ok && skill == e.Skill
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
var familyTitles = map[string]string{
	"跟着宝宝说": "babble",
	"你在看什么": "babble",
	"小手挥一挥": "babble",
	"学个表情": "babble",
	"小手藏哪儿啦": "babble",
	"叫叫小名": "babble",
	"小球还在吗": "vocabulary",
	"一推就跑啦": "vocabulary",
	"从篮子里拿出来": "vocabulary",
	"摸一摸": "vocabulary",
	"拍拍停停": "sounds",
	"听一声，等一等": "sounds",
}
