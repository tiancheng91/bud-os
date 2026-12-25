// Package storage owns private device SQLite files. One connection per store
// bounds the page cache and serializes its transactions.
package storage

import (
	"database/sql"
	"errors"
	"net/url"
	"path/filepath"

	_ "github.com/mattn/go-sqlite3"
)

func Open(path, schema string) (*sql.DB, error) {
	if !filepath.IsAbs(path) {
		return nil, errors.New("private database path required")
	}
	uri := url.URL{Scheme: "file", Path: path, RawQuery: "_busy_timeout=5000&_cache_size=-512"}
	db, err := sql.Open("sqlite3", uri.String())
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1)
	if _, err = db.Exec(schema); err != nil {
		db.Close()
		return nil, err
	}
	return db, nil
}
