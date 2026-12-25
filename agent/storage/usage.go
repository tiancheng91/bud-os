package storage

import (
	"database/sql"
	"errors"
	"sync"
	"time"
)

// Keep the Android SQLiteOpenHelper v2 layout so upgrades use the original
// usage.db in place. Only daily counters are retained, never request contents.
const usageSchema = `CREATE TABLE IF NOT EXISTS daily(
	day TEXT PRIMARY KEY, turns INTEGER DEFAULT 0, stories INTEGER DEFAULT 0,
	seconds INTEGER DEFAULT 0, characters INTEGER DEFAULT 0, uncached INTEGER DEFAULT 0,
	cached INTEGER DEFAULT 0, output INTEGER DEFAULT 0, missing INTEGER DEFAULT 0,
	audio_ms INTEGER DEFAULT 0, prior_seconds INTEGER DEFAULT 0)`

const usageDays = 30

type DailyUsage struct {
	Day          string `json:"day"`
	Turns        int64  `json:"turns"`
	Stories      int64  `json:"stories"`
	Seconds      int64  `json:"seconds"`
	Characters   int64  `json:"characters"`
	Uncached     int64  `json:"uncached"`
	Cached       int64  `json:"cached"`
	Output       int64  `json:"output"`
	Missing      int64  `json:"missing"`
	AudioMS      int64  `json:"audio_ms"`
	PriorSeconds int64  `json:"prior_seconds"`
}

type Usage struct {
	db     *sql.DB
	mu     sync.Mutex
	pruned string
}

func OpenUsage(path string) (*Usage, error) {
	db, err := Open(path, usageSchema)
	if err != nil {
		return nil, err
	}
	if err = migrateUsage(db); err != nil {
		db.Close()
		return nil, err
	}
	return &Usage{db: db}, nil
}

func migrateUsage(db *sql.DB) error {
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
	case 0: // The new schema already contains the two duration columns.
	case 1:
		// Old builds stored only rounded billed seconds. Never invent audio
		// durations from them or inflate prior_seconds on subsequent opens.
		if _, err = tx.Exec(`ALTER TABLE daily ADD COLUMN audio_ms INTEGER DEFAULT 0;
			ALTER TABLE daily ADD COLUMN prior_seconds INTEGER DEFAULT 0;
			UPDATE daily SET prior_seconds=seconds`); err != nil {
			return err
		}
	case 2:
		return tx.Commit()
	default:
		return errors.New("unsupported usage database version")
	}
	if _, err = tx.Exec("PRAGMA user_version=2"); err != nil {
		return err
	}
	return tx.Commit()
}

func (u *Usage) Close() error { return u.db.Close() }

// Android supplies a local civil date. Calendar arithmetic here needs neither
// a zone database nor the assumption that a local day lasts exactly 24 hours.
func (u *Usage) period(today string) (time.Time, string, error) {
	d, err := time.Parse(time.DateOnly, today)
	if err != nil {
		return d, "", err
	}
	first := d.AddDate(0, 0, 1-usageDays).Format(time.DateOnly)
	u.mu.Lock()
	defer u.mu.Unlock()
	if u.pruned != today {
		if _, err = u.db.Exec("DELETE FROM daily WHERE day < ?", first); err == nil {
			u.pruned = today
		}
	}
	return d, first, err
}

func (u *Usage) Add(day, kind string, units, cached, output int64) error {
	if units < 0 || cached < 0 || output < 0 {
		return errors.New("negative usage")
	}
	var delta DailyUsage
	switch kind {
	case "turn":
		delta.Turns = units
	case "story":
		delta.Stories = units
	case "tts":
		delta.Characters = units
	case "asr_ms":
		delta.AudioMS = units
		// Round each request separately before accumulating its daily total.
		delta.Seconds = units / 1000
		if units%1000 != 0 {
			delta.Seconds++
		}
	case "llm":
		delta.Uncached, delta.Cached, delta.Output = units, cached, output
	case "missing":
		delta.Missing = units
	default:
		return errors.New("unknown usage kind")
	}
	if _, _, err := u.period(day); err != nil {
		return err
	}
	// One atomic write covers both billed and raw duration, or all LLM fields.
	_, err := u.db.Exec(`INSERT INTO daily(day,turns,stories,seconds,characters,uncached,cached,output,missing,audio_ms)
		VALUES(?,?,?,?,?,?,?,?,?,?) ON CONFLICT(day) DO UPDATE SET
		turns=turns+excluded.turns,stories=stories+excluded.stories,
		seconds=seconds+excluded.seconds,characters=characters+excluded.characters,
		uncached=uncached+excluded.uncached,cached=cached+excluded.cached,
		output=output+excluded.output,missing=missing+excluded.missing,audio_ms=audio_ms+excluded.audio_ms`,
		day, delta.Turns, delta.Stories, delta.Seconds, delta.Characters, delta.Uncached, delta.Cached, delta.Output, delta.Missing, delta.AudioMS)
	return err
}

// Recent includes empty days so the parent page can navigate by calendar date.
func (u *Usage) Recent(today string) ([]DailyUsage, error) {
	d, first, err := u.period(today)
	if err != nil {
		return nil, err
	}
	rows, err := u.db.Query(`SELECT day,turns,stories,seconds,characters,uncached,cached,output,
		missing,audio_ms,prior_seconds FROM daily WHERE day BETWEEN ? AND ?`, first, today)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	daily := make(map[string]DailyUsage, usageDays)
	for rows.Next() {
		var row DailyUsage
		if err := rows.Scan(&row.Day, &row.Turns, &row.Stories, &row.Seconds, &row.Characters, &row.Uncached, &row.Cached,
			&row.Output, &row.Missing, &row.AudioMS, &row.PriorSeconds); err != nil {
			return nil, err
		}
		daily[row.Day] = row
	}
	if err = rows.Err(); err != nil {
		return nil, err
	}
	result := make([]DailyUsage, usageDays)
	for i := range result {
		day := d.AddDate(0, 0, -i).Format(time.DateOnly)
		result[i] = daily[day]
		result[i].Day = day
	}
	return result, nil
}
