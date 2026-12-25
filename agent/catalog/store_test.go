package catalog

import (
	"bud/storage"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
)

func must(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}
func open(t *testing.T, path, version string) *Store {
	t.Helper()
	s, err := Open(path, version)
	must(t, err)
	t.Cleanup(func() { s.Close() })
	return s
}

func TestUpgradeV5(t *testing.T) {
	path := filepath.Join(t.TempDir(), "bud.db")
	old := strings.Replace(schema, ",\n identity TEXT NOT NULL DEFAULT ''\n);", "\n);", 1)
	if old == schema {
		t.Fatal("fixture must predate identity column")
	}
	db, err := storage.Open(path, old)
	must(t, err)
	const uri = "content://docs/tree/primary%3AMusic/document/primary%3AMusic%2F%E9%B8%AD%20%2B%20test!.wav"
	const key = "content://docs/document/primary%3AMusic%2F%E9%B8%AD%20%2B%20test!.wav"
	if identity(uri) != key || identity(key) != key || identity("file:///song") != "file:///song" {
		t.Fatal(identity(uri))
	}
	_, err = db.Exec("PRAGMA user_version=5; INSERT INTO media(uri,title,cat,ai_version,ai_question) VALUES(?, '小鸭',2,'v2','小鸭呢？')", uri)
	must(t, err)
	_, err = db.Exec("INSERT INTO favorites VALUES(?)", key)
	must(t, err)
	_, err = db.Exec("INSERT INTO manual_tags(identity,album,artist,genre) VALUES(?, '亲子', '', '')", key)
	must(t, err)
	_, err = db.Exec("INSERT INTO listening VALUES(?,3,1,2000)", key)
	must(t, err)
	_, err = db.Exec("INSERT INTO progress VALUES(?,5321)", key)
	must(t, err)
	for i := 0; i < PageSize+1; i++ {
		_, err = db.Exec("INSERT INTO media(uri,title,cat) VALUES(?, '数字',1)", fmt.Sprintf("z%03d", i))
		must(t, err)
	}
	must(t, db.Close())
	s := open(t, path, "v2")
	rows, err := s.Songs("")
	must(t, err)
	if len(rows) != PageSize || !rows[0].Favorite || rows[0].Album != "亲子" || rows[0].Question != "小鸭呢？" || rows[0].NeedsTagging {
		t.Fatal(rows[0])
	}
	var missing int
	must(t, s.db.QueryRow("SELECT count(*) FROM media WHERE identity=''").Scan(&missing))
	if missing != 0 {
		t.Fatal(missing)
	}
	other := strings.Replace(uri, "primary%3AMusic/", "primary%3A/", 1)
	if ms, e := s.Position(other); e != nil || ms != 5321 {
		t.Fatal(ms, e)
	}
	h, err := s.History("")
	must(t, err)
	if len(h) != 1 || h[0] != (History{uri, 3, 1, 2000}) {
		t.Fatal(h)
	}
	// Switching grants retains progress and favorites while only the new URI is playable.
	scan, err := s.Begin(0)
	must(t, err)
	defer scan.Abort()
	ids, err := scan.Changed([]Stamp{{URI: other}, {URI: uri}})
	must(t, err)
	if !slices.Equal(ids, []int{0}) {
		t.Fatal(ids)
	}
	must(t, scan.Stage([]Item{{Song: Song{URI: other, Title: "小鸭", Category: 0}}}))
	must(t, scan.Commit())
	rows, err = s.Songs("")
	must(t, err)
	if rows[0].URI != other || !rows[0].Favorite || rows[0].AlbumSource != "manual" {
		t.Fatal(rows[0])
	}
	h, err = s.History("")
	must(t, err)
	if len(h) != 1 || h[0].URI != other {
		t.Fatal(h)
	}
}

func TestCatalogOverridesAndVersions(t *testing.T) {
	path := filepath.Join(t.TempDir(), "bud.db")
	s := open(t, path, "v1")
	item := Item{Song: Song{URI: "a", Title: "英文童谣 磨耳朵", Tags: Tags{Album: "小鸭"}, AlbumSource: "embedded"}}
	must(t, s.Upsert(item))
	must(t, s.Save("a", 5253))
	must(t, s.Favorite("a", true))
	must(t, s.Favorite("a", true))
	for i, skipped := range []bool{false, false, true} {
		must(t, s.RecordPlay("a", skipped, int64(300-i)))
	}
	get := func() Song {
		rows, err := s.Songs("")
		must(t, err)
		if len(rows) != 1 {
			t.Fatal(rows)
		}
		return rows[0]
	}
	if !get().NeedsTagging {
		t.Fatal("new row already tagged")
	}
	_, err := s.TagNext("")
	must(t, err)
	if a := get(); a.NeedsTagging || a.Language != "英文" || a.Scene != "磨耳朵" || a.ContentType != "童谣" {
		t.Fatal(a)
	}
	must(t, s.Suggest("a", Tags{Artist: "no repeat"}))
	if get().Artist != "" {
		t.Fatal("replaced same version")
	}
	must(t, s.Edit("a", Tags{Album: " 手动\n", Question: "一起玩？", Vocal: "纯音乐"}))
	if a := get(); a.Language != "" || a.Album != "手动" || a.AlbumSource != "manual" || !a.CustomQuestion || !a.Favorite {
		t.Fatal(a)
	}
	must(t, s.Close())
	s = open(t, path, "v2")
	if a := get(); !a.NeedsTagging || a.Scene != "" {
		t.Fatal(a)
	}
	must(t, s.Suggest("a", Tags{}))
	must(t, s.Suggest("a", Tags{Album: "重复", Artist: "重复"}))
	if a := get(); a.NeedsTagging || a.Artist != "" {
		t.Fatal(a)
	}
	must(t, s.Upsert(item))
	if a := get(); !a.NeedsTagging || a.Album != "手动" || !a.Favorite {
		t.Fatal(a)
	}
	must(t, s.Edit("a", Tags{}))
	must(t, s.Suggest("a", Tags{Album: "不能覆盖", Artist: "歌手", Language: "双语", Question: "是谁？"}))
	if a := get(); a.Album != "小鸭" || a.AlbumSource != "embedded" || a.ArtistSource != "ai" || a.Question != "是谁？" || a.CustomQuestion {
		t.Fatal(a)
	}
	must(t, s.Favorite("a", false))
	if get().Favorite {
		t.Fatal("favorite")
	}
	h, err := s.History("")
	must(t, err)
	if len(h) != 1 || h[0] != (History{"a", 2, 1, 300}) {
		t.Fatal(h)
	}
	must(t, s.ClearHistory("a"))
	h, err = s.History("")
	must(t, err)
	if len(h) != 0 {
		t.Fatal(h)
	}
	must(t, s.Remove("a"))
	if ms, err := s.Position("a"); ms != 5253 || err != nil {
		t.Fatal(ms, err)
	}
}

func TestAbortDoesNotPublishPartialScan(t *testing.T) {
	s := open(t, filepath.Join(t.TempDir(), "bud.db"), "v1")
	must(t, s.Upsert(Item{Song: Song{URI: "old", Title: "原曲", Category: 0}, Size: 12, Modified: 21, Path: "folder"}))
	must(t, s.Upsert(Item{Song: Song{URI: "other", Title: "别的", Category: 1}}))
	scan, err := s.Begin(0)
	must(t, err)
	if _, err := s.Begin(1); err == nil {
		t.Fatal("concurrent scans")
	}
	ids, err := scan.Changed([]Stamp{{"old", 12, 21, "folder"}, {"new", 0, 0, ""}, {"new", 0, 0, ""}})
	must(t, err)
	if !slices.Equal(ids, []int{1}) {
		t.Fatal(ids)
	}
	if scan.Commit() == nil || scan.Stage([]Item{{Song: Song{URI: "bad"}}}) == nil {
		t.Fatal("incomplete or mismatched scan")
	}
	must(t, scan.Stage([]Item{{Song: Song{URI: "new", Title: "新曲"}}}))
	// Playback reads and writes stay available before publication.
	must(t, s.Save("old", 1))
	rows, err := s.Songs("")
	must(t, err)
	if len(rows) != 2 || rows[0].URI != "old" {
		t.Fatal(rows)
	}
	scan.Abort()
	scan.Abort()
	if _, err := os.Stat(s.scratch); !os.IsNotExist(err) {
		t.Fatal("scratch remained after abort", err)
	}
	must(t, os.WriteFile(s.scratch, []byte("interrupted"), 0600))
	if scan.Commit() == nil {
		t.Fatal("terminal state")
	}
	rows, err = s.Songs("")
	must(t, err)
	if len(rows) != 2 || rows[0].URI != "old" {
		t.Fatal(rows)
	}
	scan, err = s.Begin(0)
	must(t, err)
	ids, err = scan.Changed([]Stamp{{"old", 12, 21, "moved"}})
	must(t, err)
	if len(ids) != 1 {
		t.Fatal("renamed row needs extraction")
	}
	scan.Abort()
	scan, err = s.Begin(0)
	must(t, err)
	must(t, scan.Commit())
	rows, err = s.Songs("")
	must(t, err)
	if len(rows) != 1 || rows[0].URI != "other" {
		t.Fatal(rows)
	}
}

func TestPaginatedScan(t *testing.T) {
	s := open(t, filepath.Join(t.TempDir(), "bud.db"), "v2")
	scan, err := s.Begin(-1)
	must(t, err)
	defer scan.Abort()
	if _, err := scan.Changed(make([]Stamp, PageSize+1)); err == nil {
		t.Fatal("unbounded batch")
	}
	const total = 5000
	for i := 0; i < total; i += PageSize {
		var items []Item
		var stamps []Stamp
		for j := i; j < min(i+PageSize, total); j++ {
			uri := fmt.Sprintf("file:///m/%04d", j)
			stamps = append(stamps, Stamp{uri, 23, 34, "音乐"})
			items = append(items, Item{Song: Song{URI: uri, Title: "标题", Category: j % 3}, Size: 23, Modified: 34, Path: "音乐"})
		}
		ids, err := scan.Changed(stamps)
		must(t, err)
		if len(ids) != len(items) {
			t.Fatal(ids)
		}
		must(t, scan.Stage(items))
	}
	if _, err := scan.Changed([]Stamp{{URI: "extra"}}); err == nil {
		t.Fatal("scan limit")
	}
	must(t, scan.Commit())
	if _, err := os.Stat(s.scratch); !os.IsNotExist(err) {
		t.Fatal("scratch remained after commit", err)
	}
	pos := ""
	count := 0
	for {
		page, err := s.Songs(pos)
		must(t, err)
		if len(page) == 0 {
			break
		}
		if len(page) > PageSize {
			t.Fatal(len(page))
		}
		for _, item := range page {
			if item.URI <= pos {
				t.Fatal("page duplicate")
			}
			pos = item.URI
			count++
		}
	}
	if count != total {
		t.Fatal(count)
	}
}

func TestRowFormat(t *testing.T) {
	var item Item
	must(t, json.Unmarshal([]byte(`{"uri":"file:///a","cat":2,"track":5,"title":"小鸭","content_type":"故事","modified":123,"size":99}`), &item))
	if item.URI != "file:///a" || item.Category != 2 || item.ContentType != "故事" || item.Size != 99 || item.Modified != 123 {
		t.Fatal(item)
	}
}
