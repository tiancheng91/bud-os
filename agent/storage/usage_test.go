package storage

import (
	"encoding/json"
	"path/filepath"
	"sync"
	"testing"
)

func checkUsage(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

func TestUsageAndroidUpgrade(t *testing.T) {
	// The original v1 database only had rounded seconds. Simulate opening
	// it in the new app, recording new audio on that date and reopening v2.
	path := filepath.Join(t.TempDir(), "usage.db")
	db, err := Open(path, `CREATE TABLE daily(day TEXT PRIMARY KEY, turns INTEGER DEFAULT 0,
		stories INTEGER DEFAULT 0, seconds INTEGER DEFAULT 0, characters INTEGER DEFAULT 0,
		uncached INTEGER DEFAULT 0, cached INTEGER DEFAULT 0, output INTEGER DEFAULT 0,
		missing INTEGER DEFAULT 0);
		INSERT INTO daily(day, turns, seconds, cached) VALUES ('2026-12-25', 2, 7, 65);
		PRAGMA user_version = 1`)
	checkUsage(t, err)
	checkUsage(t, db.Close())
	u, err := OpenUsage(path)
	checkUsage(t, err)
	const today = "2026-12-25"
	days, err := u.Recent(today)
	checkUsage(t, err)
	want := DailyUsage{Day: today, Turns: 2, Seconds: 7, PriorSeconds: 7, Cached: 65}
	if days[0] != want {
		t.Fatalf("v1 counters = %+v", days[0])
	}
	for range 2 {
		checkUsage(t, u.Add(today, "asr_ms", 600, 0, 0))
	}
	checkUsage(t, u.Close())

	v2, err := OpenUsage(path)
	checkUsage(t, err)
	defer v2.Close()
	var version int
	checkUsage(t, v2.db.QueryRow("PRAGMA user_version").Scan(&version))
	days, err = v2.Recent(today)
	checkUsage(t, err)
	want.Seconds = 9
	want.AudioMS = 1200
	if version != 2 || days[0] != want {
		t.Fatalf("v2 counters = %+v, version %d", days[0], version)
	}
}

func TestUsageDaysAndBilling(t *testing.T) {
	if _, err := OpenUsage("usage.db"); err == nil {
		t.Fatal("relative db accepted")
	}
	u, err := OpenUsage(filepath.Join(t.TempDir(), "usage.db"))
	checkUsage(t, err)
	defer u.Close()
	const today = "2028-03-01"
	checkUsage(t, u.Add("2028-01-31", "story", 1, 0, 0))
	checkUsage(t, u.Add("2028-02-01", "turn", 4, 0, 0))
	checkUsage(t, u.Add(today, "story", 1, 0, 0))
	checkUsage(t, u.Add(today, "turn", 2, 0, 0))
	checkUsage(t, u.Add(today, "tts", 100, 0, 0))
	checkUsage(t, u.Add(today, "llm", 40, 60, 12))
	checkUsage(t, u.Add(today, "missing", 3, 0, 0))
	for _, ms := range []int64{0, 1, 999, 1000, 1001} {
		checkUsage(t, u.Add(today, "asr_ms", ms, 0, 0))
	}
	if u.Add(today, "unknown", 9, 0, 0) == nil || u.Add(today, "llm", -1, 0, 0) == nil ||
		u.Add("not a day", "turn", 1, 0, 0) == nil || u.Add("2027-02-29", "turn", 1, 0, 0) == nil {
		t.Fatal("invalid event accepted")
	}
	days, err := u.Recent(today)
	checkUsage(t, err)
	want := DailyUsage{Day: today, Turns: 2, Stories: 1, Seconds: 5, AudioMS: 3001, Characters: 100,
		Uncached: 40, Cached: 60, Output: 12, Missing: 3}
	if len(days) != 30 || days[0] != want || days[1] != (DailyUsage{Day: "2028-02-29"}) ||
		days[29] != (DailyUsage{Day: "2028-02-01", Turns: 4}) {
		t.Fatalf("wrong usage period: %+v", days)
	}
	var count int
	checkUsage(t, u.db.QueryRow("SELECT count(*) FROM daily").Scan(&count))
	if count != 3 {
		t.Fatalf("query removed older dates: %d", count)
	}
	// All UI fields are present, even for days without receipts.
	encoded, err := json.Marshal(days[1])
	checkUsage(t, err)
	var fields map[string]any
	checkUsage(t, json.Unmarshal(encoded, &fields))
	for _, name := range []string{"day", "turns", "stories", "seconds", "characters", "uncached", "cached", "output", "missing", "audio_ms", "prior_seconds"} {
		if fields[name] == nil {
			t.Fatal("missing field", name)
		}
	}
}

func TestUsageConcurrent(t *testing.T) {
	u, err := OpenUsage(filepath.Join(t.TempDir(), "usage.db"))
	checkUsage(t, err)
	defer u.Close()
	const day = "2026-12-26"
	var wg sync.WaitGroup
	for range 20 {
		wg.Go(func() {
			if err := u.Add(day, "llm", 12, 5, 7); err != nil {
				t.Error(err)
			}
		})
	}
	wg.Wait()
	days, err := u.Recent(day)
	checkUsage(t, err)
	if days[0] != (DailyUsage{Day: day, Uncached: 240, Cached: 100, Output: 140}) {
		t.Fatal(days[0])
	}
}

func TestUsageRetainedAcrossYears(t *testing.T) {
	path := filepath.Join(t.TempDir(), "usage.db")
	u, err := OpenUsage(path)
	checkUsage(t, err)
	checkUsage(t, u.Add("2024-02-29", "llm", 100, 200, 10))
	checkUsage(t, u.Add("2034-03-01", "turn", 1, 0, 0))
	_, err = u.Recent("2034-03-01")
	checkUsage(t, err)
	checkUsage(t, u.Close())
	u, err = OpenUsage(path)
	checkUsage(t, err)
	defer u.Close()
	checkUsage(t, u.Add("2024-02-29", "llm", 5, 6, 7))
	page, err := u.Recent("2024-03-01")
	checkUsage(t, err)
	if page[1] != (DailyUsage{Day: "2024-02-29", Uncached: 105, Cached: 206, Output: 17}) {
		t.Fatal(page[1])
	}
	var n int
	checkUsage(t, u.db.QueryRow("SELECT count(*) FROM daily").Scan(&n))
	if n != 2 {
		t.Fatal(n)
	}
}
