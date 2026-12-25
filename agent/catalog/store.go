// Package catalog owns BudOS's private music index. Only Android opens media
// documents. The database keeps their playable URI separate from the stable key.
package catalog

import (
	"database/sql"
	"errors"
	"net/url"
	"strings"
	"unicode"

	"bud/storage"
)

const PageSize = 32

var ErrInvalid = errors.New("invalid catalog data")

const schema = `
CREATE TABLE IF NOT EXISTS media(
 uri TEXT PRIMARY KEY, title TEXT, cat INTEGER,
 album TEXT NOT NULL DEFAULT '', artist TEXT NOT NULL DEFAULT '', genre TEXT NOT NULL DEFAULT '',
 source_path TEXT NOT NULL DEFAULT '', track INTEGER NOT NULL DEFAULT 0,
 size_bytes INTEGER NOT NULL DEFAULT 0, modified_ms INTEGER NOT NULL DEFAULT 0,
 group_name TEXT NOT NULL DEFAULT '', album_src TEXT NOT NULL DEFAULT '',
 artist_src TEXT NOT NULL DEFAULT '', genre_src TEXT NOT NULL DEFAULT '',
 ai_album TEXT NOT NULL DEFAULT '', ai_artist TEXT NOT NULL DEFAULT '', ai_genre TEXT NOT NULL DEFAULT '',
 ai_version TEXT NOT NULL DEFAULT '', language TEXT NOT NULL DEFAULT '', ai_language TEXT NOT NULL DEFAULT '',
 content_type TEXT NOT NULL DEFAULT '', ai_content_type TEXT NOT NULL DEFAULT '',
 vocal TEXT NOT NULL DEFAULT '', ai_vocal TEXT NOT NULL DEFAULT '',
 tempo TEXT NOT NULL DEFAULT '', ai_tempo TEXT NOT NULL DEFAULT '',
 scene TEXT NOT NULL DEFAULT '', ai_scene TEXT NOT NULL DEFAULT '', ai_question TEXT NOT NULL DEFAULT '',
 identity TEXT NOT NULL DEFAULT ''
);
CREATE TABLE IF NOT EXISTS progress(uri TEXT PRIMARY KEY, ms INTEGER);
CREATE TABLE IF NOT EXISTS favorites(identity TEXT PRIMARY KEY);
CREATE TABLE IF NOT EXISTS listening(
 identity TEXT PRIMARY KEY, plays INTEGER NOT NULL, skips INTEGER NOT NULL, last_played INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS manual_tags(
 identity TEXT PRIMARY KEY, album TEXT NOT NULL, artist TEXT NOT NULL, genre TEXT NOT NULL,
 language TEXT NOT NULL DEFAULT '', content_type TEXT NOT NULL DEFAULT '', vocal TEXT NOT NULL DEFAULT '',
 tempo TEXT NOT NULL DEFAULT '', scene TEXT NOT NULL DEFAULT '', question TEXT NOT NULL DEFAULT ''
);`

type Store struct {
	db      *sql.DB
	version string
	scratch string
}

func Open(path, version string) (*Store, error) {
	if strings.TrimSpace(version) == "" {
		return nil, ErrInvalid
	}
	db, err := storage.Open(path, schema)
	if err != nil {
		return nil, err
	}
	s := &Store{db: db, version: version, scratch: path + ".catalog-scan.tmp"}
	if err = s.prepare(); err != nil {
		db.Close()
		return nil, err
	}
	return s, nil
}
func (s *Store) Close() error { return s.db.Close() }

// Preserve Android v5 rows in place. Only materialize the document identity
// for indexed joins. Old progress, overrides and favorites already use this key.
func (s *Store) prepare() error {
	var version int
	if err := s.db.QueryRow("PRAGMA user_version").Scan(&version); err != nil {
		return err
	}
	if version == 6 {
		return nil
	}
	if version != 0 && version != 5 {
		return errors.New("unsupported catalog version")
	}
	tx, err := s.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	var present int
	if err = tx.QueryRow("SELECT count(*) FROM pragma_table_info('media') WHERE name='identity'").Scan(&present); err != nil {
		return err
	}
	if present == 0 {
		if _, err = tx.Exec("ALTER TABLE media ADD COLUMN identity TEXT NOT NULL DEFAULT ''"); err != nil {
			return err
		}
		after := ""
		for {
			rows, err := tx.Query("SELECT uri FROM media WHERE uri>? ORDER BY uri LIMIT ?", after, PageSize)
			if err != nil {
				return err
			}
			var uris []string
			for rows.Next() {
				var uri string
				if err = rows.Scan(&uri); err != nil {
					rows.Close()
					return err
				}
				uris = append(uris, uri)
			}
			rows.Close()
			if err = rows.Err(); err != nil {
				return err
			}
			for _, uri := range uris {
				if _, err = tx.Exec("UPDATE media SET identity=? WHERE uri=?", identity(uri), uri); err != nil {
					return err
				}
				after = uri
			}
			if len(uris) < PageSize {
				break
			}
		}
	}
	if _, err = tx.Exec("CREATE INDEX IF NOT EXISTS media_identity ON media(identity); PRAGMA user_version=6"); err != nil {
		return err
	}
	return tx.Commit()
}

// Equivalent to DocumentsContract.buildDocumentUri(authority, getDocumentId(uri)).
// Android's Uri.encode differs from url.PathEscape for e.g. colons and plus signs.
func identity(raw string) string {
	if !strings.HasPrefix(raw, "content://") {
		return raw
	}
	u, err := url.Parse(raw)
	if err != nil || u.Host == "" {
		return raw
	}
	parts := strings.Split(u.EscapedPath(), "/")
	if len(parts) < 5 || parts[1] != "tree" || parts[3] != "document" || parts[4] == "" {
		return raw
	}
	id, err := url.PathUnescape(parts[4])
	if err != nil {
		return raw
	}
	var b strings.Builder
	b.WriteString("content://" + u.Host + "/document/")
	const hex = "0123456789ABCDEF"
	for i := 0; i < len(id); i++ {
		c := id[i]
		if c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || strings.IndexByte("_-!.~'()*", c) >= 0 {
			b.WriteByte(c)
			continue
		}
		b.WriteByte('%')
		b.WriteByte(hex[c>>4])
		b.WriteByte(hex[c&15])
	}
	return b.String()
}

func (s *Store) Save(uri string, ms int64) error {
	_, err := s.db.Exec("INSERT OR REPLACE INTO progress(uri,ms) VALUES(?,?)", identity(uri), ms)
	return err
}
func (s *Store) Position(uri string) (int64, error) {
	var ms int64
	err := s.db.QueryRow("SELECT ms FROM progress WHERE uri=?", identity(uri)).Scan(&ms)
	if errors.Is(err, sql.ErrNoRows) {
		return 0, nil
	}
	return ms, err
}
func (s *Store) Favorite(uri string, favorite bool) error {
	query := "DELETE FROM favorites WHERE identity=?"
	if favorite {
		query = "INSERT OR IGNORE INTO favorites(identity) VALUES(?)"
	}
	_, err := s.db.Exec(query, identity(uri))
	return err
}
func (s *Store) RecordPlay(uri string, skipped bool, now int64) error {
	play, skip := 1, 0
	if skipped {
		play, skip = 0, 1
	}
	_, err := s.db.Exec(`INSERT INTO listening(identity,plays,skips,last_played) VALUES(?,?,?,?)
 ON CONFLICT(identity) DO UPDATE SET plays=plays+excluded.plays,skips=skips+excluded.skips,
 last_played=max(last_played,excluded.last_played)`, identity(uri), play, skip, now)
	return err
}
func (s *Store) ClearHistory(uri string) error {
	_, err := s.db.Exec("DELETE FROM listening WHERE identity=?", identity(uri))
	return err
}
func (s *Store) Remove(uri string) error {
	_, err := s.db.Exec("DELETE FROM media WHERE uri=?", uri)
	return err
}

type History struct {
	URI        string `json:"uri"`
	Plays      int    `json:"plays"`
	Skips      int    `json:"skips"`
	LastPlayed int64  `json:"last"`
}

func (s *Store) History(after string) ([]History, error) {
	rows, err := s.db.Query(`SELECT m.uri,l.plays,l.skips,l.last_played FROM media m
 JOIN listening l ON l.identity=m.identity WHERE m.uri>? ORDER BY m.uri LIMIT ?`, after, PageSize)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]History, 0, PageSize)
	for rows.Next() {
		var h History
		if err = rows.Scan(&h.URI, &h.Plays, &h.Skips, &h.LastPlayed); err != nil {
			return nil, err
		}
		out = append(out, h)
	}
	return out, rows.Err()
}

type Tags struct {
	Album       string `json:"album,omitempty"`
	Artist      string `json:"artist,omitempty"`
	Genre       string `json:"genre,omitempty"`
	Language    string `json:"language,omitempty"`
	ContentType string `json:"content_type,omitempty"`
	Vocal       string `json:"vocal,omitempty"`
	Tempo       string `json:"tempo,omitempty"`
	Scene       string `json:"scene,omitempty"`
	Question    string `json:"question,omitempty"`
}

func clean(s string) string {
	var b strings.Builder
	n := 0
	for _, c := range strings.TrimSpace(s) {
		if unicode.IsControl(c) {
			continue
		}
		b.WriteRune(c)
		n++
		if n >= 128 {
			break
		}
	}
	return b.String()
}
func (t Tags) cleaned() Tags {
	return Tags{clean(t.Album), clean(t.Artist), clean(t.Genre), clean(t.Language), clean(t.ContentType), clean(t.Vocal), clean(t.Tempo), clean(t.Scene), clean(t.Question)}
}
func (s *Store) Edit(uri string, t Tags) error {
	t = t.cleaned()
	if t == (Tags{}) {
		_, err := s.db.Exec("DELETE FROM manual_tags WHERE identity=?", identity(uri))
		return err
	}
	_, err := s.db.Exec(`INSERT OR REPLACE INTO manual_tags(identity,album,artist,genre,language,content_type,
 vocal,tempo,scene,question) VALUES(?,?,?,?,?,?,?,?,?,?)`, identity(uri), t.Album, t.Artist, t.Genre, t.Language, t.ContentType, t.Vocal, t.Tempo, t.Scene, t.Question)
	return err
}
