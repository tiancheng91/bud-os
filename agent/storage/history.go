package storage

import (
	"database/sql"
	"errors"
)

const historyLimit = 50

// History stores opaque Android Keystore ciphertext. No keys or plain text cross
// this boundary. Preserve both the original SQLiteOpenHelper table and row IDs.
type History struct{ db *sql.DB }

func OpenHistory(path string) (*History, error) {
	db, err := Open(path, "CREATE TABLE IF NOT EXISTS turns(id INTEGER PRIMARY KEY, sealed BLOB NOT NULL)")
	if err != nil {
		return nil, err
	}
	var version int
	if err = db.QueryRow("PRAGMA user_version").Scan(&version); err == nil {
		switch version {
		case 0:
			_, err = db.Exec("PRAGMA user_version=1")
		case 1:
			// Existing Android database.
		default:
			err = errors.New("unsupported dialogue database version")
		}
	}
	if err != nil {
		db.Close()
		return nil, err
	}
	return &History{db: db}, nil
}

func (h *History) Append(sealed []byte) error {
	if len(sealed) == 0 {
		return errors.New("empty sealed turn")
	}
	tx, err := h.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	if _, err = tx.Exec("INSERT INTO turns(sealed) VALUES (?)", sealed); err != nil {
		return err
	}
	if _, err = tx.Exec("DELETE FROM turns WHERE id NOT IN (SELECT id FROM turns ORDER BY id DESC LIMIT ?)", historyLimit); err != nil {
		return err
	}
	return tx.Commit()
}

func (h *History) Recent() ([][]byte, error) {
	rows, err := h.db.Query("SELECT sealed FROM turns ORDER BY id DESC LIMIT ?", historyLimit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var turns [][]byte
	for rows.Next() {
		var sealed []byte
		if err = rows.Scan(&sealed); err != nil {
			return nil, err
		}
		turns = append(turns, sealed)
	}
	return turns, rows.Err()
}

func (h *History) Clear() error {
	_, err := h.db.Exec("DELETE FROM turns")
	return err
}

func (h *History) Close() error { return h.db.Close() }
