package storage

import (
	"path/filepath"
	"testing"
)

func TestActivityTotals(t *testing.T) {
	path := filepath.Join(t.TempDir(), "usage.db")
	const day = "2026-12-28"
	s, err := OpenUsage(path)
	checkUsage(t, err)
	checkUsage(t, s.AddTime(day, 8, 17000))
	checkUsage(t, s.AddTime(day, 8, 13000))
	checkUsage(t, s.AddTime(day, 23, 11000))
	for _, key := range []string{"song1", "song1", "song2"} {
		checkUsage(t, s.StartTrack(day, 1, key))
	}
	checkUsage(t, s.StartTrack(day, 0, "song1"))
	checkUsage(t, s.StartTrack("2026-12-29", 0, "song1"))
	if s.StartTrack(day, 2, "story") == nil || s.AddTime(day, 24, 1) == nil {
		t.Fatal("invalid dimensions accepted")
	}
	checkUsage(t, s.Close())
	s, err = OpenUsage(path)
	checkUsage(t, err)
	defer s.Close()
	got, err := s.Activity(day)
	checkUsage(t, err)
	want := ActivityDay{Tracks: [2]int64{1, 2}, Plays: [2]int64{1, 3}}
	want.Hours[8], want.Hours[23] = 30000, 11000
	if got != want {
		t.Fatalf("totals: %+v", got)
	}
	empty, err := s.Activity("2026-12-27")
	checkUsage(t, err)
	if empty != (ActivityDay{}) {
		t.Fatal("leaked other day")
	}
}
