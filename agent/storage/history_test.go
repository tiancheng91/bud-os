package storage

import (
	"bytes"
	"database/sql"
	"path/filepath"
	"testing"
)

func TestHistoryAndroidCompatibility(t *testing.T) {
	path := filepath.Join(t.TempDir(), "dialogue.db")
	// Reproduce the Android SQLiteOpenHelper version 1 schema, including
	// non-contiguous row IDs and a binary value containing NUL and invalid UTF-8.
	old, err := sql.Open("sqlite3", path)
	if err != nil {
		t.Fatal(err)
	}
	if _, err = old.Exec(`CREATE TABLE turns(id INTEGER PRIMARY KEY, sealed BLOB NOT NULL);
		PRAGMA user_version=1;
		INSERT INTO turns VALUES(2, X'00FF7181'), (90, X'AB0020CD')`); err != nil {
		t.Fatal(err)
	}
	if err = old.Close(); err != nil {
		t.Fatal(err)
	}
	h, err := OpenHistory(path)
	if err != nil {
		t.Fatal(err)
	}
	defer h.Close()
	rows, err := h.Legacy()
	if err != nil || len(rows) != 2 ||
		!bytes.Equal(rows[0].Data, []byte{0xab, 0, 0x20, 0xcd}) || !bytes.Equal(rows[1].Data, []byte{0, 0xff, 0x71, 0x81}) {
		t.Fatalf("legacy rows: %x, %v", rows, err)
	}
	const day = "2028-03-01"
	for _, row := range rows {
		if err := h.SetDay(row.ID, "2028-02-01"); err != nil {
			t.Fatal(err)
		}
	}
	if err := h.Append(day, nil); err == nil {
		t.Fatal("accepted an empty sealed turn")
	}
	for i := 0; i < 60; i++ {
		if err := h.Append(day, []byte{0xff, byte(i), 0}); err != nil {
			t.Fatal(err)
		}
	}
	if err := h.Close(); err != nil {
		t.Fatal(err)
	}
	if err := h.Append(day, []byte{1}); err == nil {
		t.Fatal("write after close")
	}
	reopened, err := OpenHistory(path)
	if err != nil {
		t.Fatal(err)
	}
	defer reopened.Close()
	var count int
	if err := reopened.db.QueryRow("SELECT count(*) FROM turns").Scan(&count); err != nil || count != 62 {
		t.Fatalf("expected all 62 on disk: %d, %v", count, err)
	}
	var cursor int64
	n := 0
	for {
		rows, err = reopened.Page(day, day, cursor)
		if err != nil || len(rows) > 21 {
			t.Fatal(err, len(rows))
		}
		for _, row := range rows[:min(len(rows), 20)] {
			if !bytes.Equal(row.Data, []byte{0xff, byte(59 - n), 0}) {
				t.Fatal("wrong order or repeated turn", n)
			}
			cursor = row.ID
			n++
		}
		if len(rows) <= 20 {
			break
		}
		if n == 20 {
			checkUsage(t, reopened.Append(day, []byte{0x01}))
		}
	}
	if n != 60 {
		t.Fatalf("read %d turns", n)
	}
	rows, err = reopened.Page(day, "2028-02-01", 0)
	if err != nil || len(rows) != 2 || rows[0].ID != 90 || rows[1].ID != 2 {
		t.Fatal("lost legacy records on day 30", rows, err)
	}
	if _, err := reopened.Page("2028-03-02", "2028-02-01", 0); err == nil {
		t.Fatal("expired page visible")
	}
	if _, err := reopened.Page(day, "2028-03-02", 0); err == nil {
		t.Fatal("future page visible")
	}
	checkUsage(t, reopened.Prune("2028-03-02"))
	checkUsage(t, reopened.db.QueryRow("SELECT count(*) FROM turns").Scan(&count))
	if count != 61 {
		t.Fatal("expected only day 31 to expire", count)
	}
	checkUsage(t, reopened.Clear())
	if rows, err := reopened.Page(day, day, 0); err != nil || len(rows) != 0 {
		t.Fatalf("clear left %d turns: %v", len(rows), err)
	}
}

func TestHistoryRollback(t *testing.T) {
	h, err := OpenHistory(filepath.Join(t.TempDir(), "dialogue.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer h.Close()
	var version int
	if err := h.db.QueryRow("PRAGMA user_version").Scan(&version); err != nil || version != 2 {
		t.Fatalf("SQLiteOpenHelper version: %d, %v", version, err)
	}
	if _, err := h.db.Exec(`WITH RECURSIVE seq(n) AS (
		SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<50
	) INSERT INTO turns(id, sealed, day) SELECT n, X'AF', '2025-01-01' FROM seq;
	CREATE TRIGGER no_delete BEFORE DELETE ON turns BEGIN SELECT RAISE(FAIL,'injected'); END;`); err != nil {
		t.Fatal(err)
	}
	if err := h.Append("2026-01-01", []byte{0xff}); err == nil {
		t.Fatal("append should fail if pruning fails")
	}
	rows, err := h.query("SELECT id,sealed FROM turns ORDER BY id DESC")
	if err != nil || len(rows) != 50 || !bytes.Equal(rows[0].Data, []byte{0xaf}) {
		t.Fatalf("pruning failure did not roll back insert: %v", err)
	}
}

func TestD10TextAndLegacyHistory(t *testing.T) {
	h, err := OpenHistory(filepath.Join(t.TempDir(), "dialogue.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer h.Close()
	const day = "2026-12-28"
	const text = `[123,"小鸟？","在树上。"]`
	checkUsage(t, h.Append(day, []byte(text)))
	checkUsage(t, h.AppendText(day, text))
	rows, err := h.Page(day, day, 0)
	if err != nil || len(rows) != 2 || !rows[0].Text || rows[1].Text || string(rows[0].Data) != text {
		t.Fatal("expected SQLite TEXT followed by legacy BLOB", err)
	}
	checkUsage(t, h.Prune("2027-01-27"))
	if rows, err := h.query("SELECT id,sealed FROM turns"); err != nil || len(rows) != 0 {
		t.Fatal("both formats must expire after 30 days", err)
	}
}
