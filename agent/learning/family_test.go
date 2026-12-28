package learning

import "testing"

func TestFamilyTitles(t *testing.T) {
	if len(familyTitles) != 12 {
		t.Fatal("unexpected number of family cards")
	}
	for title, skill := range familyTitles {
		entry := Entry{Skill: skill, Line: title, Topic: "family"}
		if !bundled(entry) {
			t.Fatal(title)
		}
		entry.Line += "!"
		if bundled(entry) {
			t.Fatal("only fixed card titles may enter the journal")
		}
	}
}
