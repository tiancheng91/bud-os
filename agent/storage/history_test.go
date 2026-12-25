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
	rows, err := h.Recent()
	if err != nil || len(rows) != 2 ||
		!bytes.Equal(rows[0], []byte{0xab, 0, 0x20, 0xcd}) || !bytes.Equal(rows[1], []byte{0, 0xff, 0x71, 0x81}) {
		t.Fatalf("legacy rows: %x, %v", rows, err)
	}
	if err := h.Append(nil); err == nil {
		t.Fatal("accepted an empty sealed turn")
	}
	for i := 0; i < 60; i++ {
		if err := h.Append([]byte{0xff, byte(i), 0}); err != nil {
			t.Fatal(err)
		}
	}
	if err := h.Close(); err != nil {
		t.Fatal(err)
	}
	if err := h.Append([]byte{1}); err == nil {
		t.Fatal("write after close")
	}
	reopened, err := OpenHistory(path)
	if err != nil {
		t.Fatal(err)
	}
	defer reopened.Close()
	var count int
	if err := reopened.db.QueryRow("SELECT count(*) FROM turns").Scan(&count); err != nil || count != 50 {
		t.Fatalf("expected exactly 50 rows on disk: %d, %v", count, err)
	}
	rows, err = reopened.Recent()
	if err != nil || len(rows) != 50 {
		t.Fatalf("read %d turns: %v", len(rows), err)
	}
	for i, row := range rows {
		if !bytes.Equal(row, []byte{0xff, byte(59 - i), 0}) {
			t.Fatalf("order mismatch at %d", i)
		}
	}
	if err := reopened.Clear(); err != nil {
		t.Fatal(err)
	}
	if rows, err := reopened.Recent(); err != nil || len(rows) != 0 {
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
	if err := h.db.QueryRow("PRAGMA user_version").Scan(&version); err != nil || version != 1 {
		t.Fatalf("SQLiteOpenHelper version: %d, %v", version, err)
	}
	if _, err := h.db.Exec(`WITH RECURSIVE seq(n) AS (
		SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n<50
	) INSERT INTO turns(id, sealed) SELECT n, X'AF' FROM seq;
	CREATE TRIGGER no_delete BEFORE DELETE ON turns BEGIN SELECT RAISE(FAIL,'injected'); END;`); err != nil {
		t.Fatal(err)
	}
	if err := h.Append([]byte{0xff}); err == nil {
		t.Fatal("append should fail if pruning fails")
	}
	rows, err := h.Recent()
	if err != nil || len(rows) != 50 || !bytes.Equal(rows[0], []byte{0xaf}) {
		t.Fatalf("pruning failure did not roll back insert: %v", err)
	}
}
