package storage

import (
	"database/sql"
	"errors"
	"time"
)

// Keep the v2 schema. SQLite preserves the storage class in the BLOB-affinity
// column: original records are BLOBs, new D10 transcripts are JSON TEXT.
type History struct{ db *sql.DB }

type SealedTurn struct {
	ID   int64
	Data []byte
	Text bool
}

func OpenHistory(path string) (*History, error) {
	db, err := Open(path, "CREATE TABLE IF NOT EXISTS turns(id INTEGER PRIMARY KEY, sealed BLOB NOT NULL)")
	if err != nil {
		return nil, err
	}
	if err := upgradeHistory(db); err != nil {
		db.Close()
		return nil, err
	}
	return &History{db: db}, nil
}

func upgradeHistory(db *sql.DB) error {
	tx, err := db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var version int
	if err = tx.QueryRow("PRAGMA user_version").Scan(&version); err != nil {
		return err
	}
	switch version {
	case 0, 1:
		_, err = tx.Exec(`ALTER TABLE turns ADD COLUMN day TEXT;
			CREATE INDEX turns_day ON turns(day,id);
			PRAGMA user_version=2`)
		if err != nil {
			return err
		}
	case 2:
	default:
		return errors.New("unsupported dialogue database version")
	}
	return tx.Commit()
}

func firstDay(today string) (string, error) {
	d, err := time.Parse(time.DateOnly, today)
	if err != nil {
		return "", err
	}
	return d.AddDate(0, 0, -29).Format(time.DateOnly), nil
}

func (h *History) Prune(today string) error {
	first, err := firstDay(today)
	if err != nil {
		return err
	}
	_, err = h.db.Exec("DELETE FROM turns WHERE day < ?", first)
	return err
}

func (h *History) Append(day string, sealed []byte) error {
	if len(sealed) == 0 {
		return errors.New("empty sealed turn")
	}
	return h.appendTurn(day, sealed)
}

func (h *History) AppendText(day, text string) error {
	if text == "" {
		return errors.New("empty transcript")
	}
	return h.appendTurn(day, text)
}

func (h *History) appendTurn(day string, value any) error {
	first, err := firstDay(day)
	if err != nil {
		return err
	}
	tx, err := h.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err = tx.Exec("INSERT INTO turns(day,sealed) VALUES (?,?)", day, value); err != nil {
		return err
	}
	if _, err = tx.Exec("DELETE FROM turns WHERE day < ?", first); err != nil {
		return err
	}
	return tx.Commit()
}

// Only Android can recover the local day from the original sealed payload.
func (h *History) Legacy() ([]SealedTurn, error) {
	return h.query("SELECT id,sealed FROM turns WHERE day IS NULL ORDER BY id DESC")
}

func (h *History) SetDay(id int64, day string) error {
	if _, err := time.Parse(time.DateOnly, day); err != nil {
		return err
	}
	_, err := h.db.Exec("UPDATE turns SET day=? WHERE id=? AND day IS NULL", day, id)
	return err
}

// Fetch one extra row for the page continuation indicator.
func (h *History) Page(today, day string, before int64) ([]SealedTurn, error) {
	first, err := firstDay(today)
	if err != nil {
		return nil, err
	}
	if _, err := time.Parse(time.DateOnly, day); err != nil || day < first || day > today || before < 0 {
		return nil, errors.New("invalid history page")
	}
	if err := h.Prune(today); err != nil {
		return nil, err
	}
	if before == 0 {
		return h.query("SELECT id,sealed FROM turns WHERE day=? ORDER BY id DESC LIMIT 21", day)
	}
	return h.query("SELECT id,sealed FROM turns WHERE day=? AND id<? ORDER BY id DESC LIMIT 21", day, before)
}

func (h *History) query(q string, args ...any) ([]SealedTurn, error) {
	rows, err := h.db.Query(q, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var result []SealedTurn
	for rows.Next() {
		var row SealedTurn
		var data any
		if err = rows.Scan(&row.ID, &data); err != nil {
			return nil, err
		}
		switch v := data.(type) {
		case []byte:
			row.Data = v
		case string:
			row.Data, row.Text = []byte(v), true
		default:
			return nil, errors.New("invalid transcript type")
		}
		result = append(result, row)
	}
	return result, rows.Err()
}

func (h *History) Clear() error {
	_, err := h.db.Exec("DELETE FROM turns")
	return err
}

func (h *History) Close() error { return h.db.Close() }
