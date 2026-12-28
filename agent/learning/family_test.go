package learning

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestFamilyTitles(t *testing.T) {
	files, err := filepath.Glob("../../courses/starter/*.tsv")
	if err != nil || len(files) != 10 {
		t.Fatal(err, files)
	}
	for _, name := range files {
		data, err := os.ReadFile(name)
		if err != nil {
			t.Fatal(err)
		}
		for _, line := range strings.Split(strings.TrimSpace(string(data)), "\n")[1:] {
			row := strings.Split(line, "\t")
			for _, title := range []string{row[1], "扩展活动"} {
				e := Entry{Skill: row[0], Line: title, Topic: "family"}
				if !bundled(e) {
					t.Fatal(name, title)
				}
				e.Line += "!"
				if bundled(e) {
					t.Fatal("non-curated title")
				}
			}
		}
	}
}
