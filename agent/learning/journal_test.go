package learning

import (
	"path/filepath"
	"testing"
)

func TestJournal(t *testing.T) {
	path := filepath.Join(t.TempDir(), "growth #1?.db")
	j, err := OpenJournal(path)
	if err != nil {
		t.Fatal(err)
	}
	e := Entry{Day: 100, Topic: "duck", Skill: "sounds", Line: "小鸭在唱歌。嘎嘎，嘎嘎。"}
	for i := range 3 {
		e.Manual = i == 2
		if err = j.Record(e); err != nil {
			t.Fatal(err)
		}
	}
	e.Line = "非内置内容"
	if j.Record(e) == nil {
		t.Fatal("accepted arbitrary speech")
	}
	if err = j.Record(Entry{Day: 101, Skill: "nursery", Topic: "cat", Line: "一首儿歌"}); err != nil {
		t.Fatal(err)
	}
	j.Close()
	j, err = OpenJournal(path)
	if err != nil {
		t.Fatal(err)
	}
	defer j.Close()
	entries, err := j.Recent(129)
	if err != nil || len(entries) != 3 || entries[0].Topic != "" || !entries[1].Manual || entries[2].Count != 2 {
		t.Fatal(entries, err)
	}
	days, err := j.LastDay(129)
	if err != nil || days["duck"] != 100 || len(days) != 1 {
		t.Fatal(days, err)
	}
	if entries, err = j.Recent(130); err != nil || len(entries) != 1 {
		t.Fatal(entries, err)
	}
	if entries, err = j.Recent(131); err != nil || len(entries) != 0 {
		t.Fatal(entries, err)
	}
}
