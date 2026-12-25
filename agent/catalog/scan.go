package catalog

import (
	"os"
	"sync"
)

type Stamp struct {
	URI      string `json:"uri"`
	Size     int64  `json:"size"`
	Modified int64  `json:"modified"`
	Path     string `json:"path"`
}
type Item struct {
	Song
	Size     int64  `json:"size"`
	Modified int64  `json:"modified"`
	Path     string `json:"path"`
}

const columns = `uri,title,cat,album,artist,genre,track,size_bytes,modified_ms,source_path,
 group_name,album_src,artist_src,genre_src,language,content_type,vocal,tempo,scene,identity`
const insertFields = ` (` + columns + `) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`

func itemArgs(v Item) []any {
	return []any{v.URI, v.Title, v.Category, v.Album, v.Artist, v.Genre, v.Track, v.Size, v.Modified, v.Path, v.Group,
		v.AlbumSource, v.ArtistSource, v.GenreSource, v.Language, v.ContentType, v.Vocal, v.Tempo, v.Scene, identity(v.URI)}
}
func valid(v Item) bool { return v.URI != "" && v.Category >= 0 && v.Category <= 2 }
func (s *Store) Upsert(item Item) error {
	if !valid(item) {
		return ErrInvalid
	}
	_, err := s.db.Exec("INSERT OR REPLACE INTO media"+insertFields, itemArgs(item)...)
	return err
}

// A provider traversal must never hold a database write transaction. Stage one
// batch at a time, then publish with two SQL statements only on success.
type Scan struct {
	store           *Store
	mu              sync.Mutex
	category, count int
	pending         []Stamp
	closed          bool
}

// This app may open a second Store for playback, but only one traversal
// per catalog can own its disposable staging file. Android has no reliable
// system /tmp. Give staging a private path and a 512 KiB page cache.
var activeScans sync.Map

func (s *Store) Begin(category int) (*Scan, error) {
	if category < -1 || category > 2 {
		return nil, ErrInvalid
	}
	if _, running := activeScans.LoadOrStore(s.scratch, true); running {
		return nil, ErrInvalid
	}
	// Reclaim an interrupted scan after process death. No authoritative rows
	// live here, so staging does not need to sync or journal each SAF batch.
	if err := os.Remove(s.scratch); err != nil && !os.IsNotExist(err) {
		activeScans.Delete(s.scratch)
		return nil, err
	}
	if _, err := s.db.Exec("ATTACH DATABASE ? AS stage", s.scratch); err != nil {
		activeScans.Delete(s.scratch)
		return nil, err
	}
	b := &Scan{store: s, category: category}
	_, err := s.db.Exec(`PRAGMA stage.cache_size=-512; PRAGMA stage.journal_mode=OFF; PRAGMA stage.synchronous=OFF;
 CREATE TABLE stage.scan_seen(identity TEXT PRIMARY KEY,uri TEXT UNIQUE NOT NULL);
 CREATE TABLE stage.scan_changes AS SELECT ` + columns + ` FROM main.media WHERE 0;`)
	if err != nil {
		b.close()
		return nil, err
	}
	return b, nil
}

// Changed returns indices relative to a bounded SAF batch. Even unchanged rows
// enter scan_seen, so removal only affects documents actually absent on commit.
func (b *Scan) Changed(batch []Stamp) ([]int, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.closed || len(b.pending) != 0 || len(batch) == 0 || len(batch) > PageSize || b.count+len(batch) > 5000 {
		return nil, ErrInvalid
	}
	tx, err := b.store.db.Begin()
	if err != nil {
		return nil, err
	}
	defer tx.Rollback()
	seen, err := tx.Prepare("INSERT OR IGNORE INTO stage.scan_seen(identity,uri) VALUES(?,?)")
	if err != nil {
		return nil, err
	}
	defer seen.Close()
	same, err := tx.Prepare(`SELECT EXISTS(SELECT 1 FROM media WHERE uri=? AND size_bytes=? AND modified_ms=?
 AND source_path=? AND (?=-1 OR cat=?))`)
	if err != nil {
		return nil, err
	}
	defer same.Close()
	var pending []Stamp
	indices := make([]int, 0, len(batch))
	for i, f := range batch {
		if f.URI == "" {
			return nil, ErrInvalid
		}
		r, err := seen.Exec(identity(f.URI), f.URI)
		if err != nil {
			return nil, err
		}
		n, err := r.RowsAffected()
		if err != nil {
			return nil, err
		}
		if n == 0 {
			continue
		}
		var unchanged bool
		if f.Size > 0 && f.Modified > 0 {
			if err = same.QueryRow(f.URI, f.Size, f.Modified, f.Path, b.category, b.category).Scan(&unchanged); err != nil {
				return nil, err
			}
		}
		if !unchanged {
			indices = append(indices, i)
			pending = append(pending, f)
		}
	}
	if err = tx.Commit(); err != nil {
		return nil, err
	}
	b.count += len(batch)
	b.pending = pending
	return indices, nil
}
func (b *Scan) Stage(batch []Item) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.closed || len(batch) == 0 || len(batch) != len(b.pending) {
		return ErrInvalid
	}
	tx, err := b.store.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	stmt, err := tx.Prepare("INSERT INTO stage.scan_changes" + insertFields)
	if err != nil {
		return err
	}
	defer stmt.Close()
	for i, v := range batch {
		f := b.pending[i]
		if !valid(v) || v.URI != f.URI || v.Size != f.Size || v.Path != f.Path || (v.Modified != 0 && v.Modified != f.Modified) || (b.category >= 0 && v.Category != b.category) {
			return ErrInvalid
		}
		if _, err = stmt.Exec(itemArgs(v)...); err != nil {
			return err
		}
	}
	if err = tx.Commit(); err != nil {
		return err
	}
	b.pending = nil
	return nil
}
func (b *Scan) Commit() error {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.closed || len(b.pending) != 0 {
		return ErrInvalid
	}
	defer b.close()
	tx, err := b.store.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	// An overlapping tree grant can change a playable URI without changing the document.
	if _, err = tx.Exec(`DELETE FROM media WHERE
 ((?=-1 OR cat=?) AND uri NOT IN (SELECT uri FROM stage.scan_seen))
 OR EXISTS (SELECT 1 FROM stage.scan_seen v WHERE v.identity=media.identity AND v.uri<>media.uri)`, b.category, b.category); err != nil {
		return err
	}
	if _, err = tx.Exec("INSERT OR REPLACE INTO media(" + columns + ") SELECT " + columns + " FROM stage.scan_changes"); err != nil {
		return err
	}
	return tx.Commit()
}
func (b *Scan) close() {
	b.closed = true
	b.pending = nil
	b.store.db.Exec("DETACH DATABASE stage")
	os.Remove(b.store.scratch)
	activeScans.Delete(b.store.scratch)
}
func (b *Scan) Abort() {
	b.mu.Lock()
	defer b.mu.Unlock()
	if !b.closed {
		b.close()
	}
}
