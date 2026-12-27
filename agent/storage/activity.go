package storage

import (
	"crypto/sha256"
	"errors"
	"time"
)

// Hour totals and per-day anonymous track identities. No audio, titles or URIs.
const activitySchema = `;
CREATE TABLE IF NOT EXISTS use_hours(
 day TEXT NOT NULL, hour INTEGER NOT NULL, ms INTEGER NOT NULL,
 PRIMARY KEY(day,hour)) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS use_tracks(
 day TEXT NOT NULL, category INTEGER NOT NULL, track BLOB NOT NULL, plays INTEGER NOT NULL,
 PRIMARY KEY(day,category,track)) WITHOUT ROWID;`

type ActivityDay struct {
	Hours [24]int64
	Tracks [2]int64
	Plays [2]int64
}

func (u *Usage) AddTime(day string, hour, ms int64) error {
	if _, err := time.Parse(time.DateOnly, day); err != nil {
		return err
	}
	if hour < 0 || hour > 23 || ms <= 0 || ms > 3600000 {
		return errors.New("invalid activity time")
	}
	_, err := u.db.Exec(`INSERT INTO use_hours VALUES(?,?,?)
 ON CONFLICT(day,hour) DO UPDATE SET ms=ms+excluded.ms`, day, hour, ms)
	return err
}

func (u *Usage) StartTrack(day string, category int64, uri string) error {
	if _, err := time.Parse(time.DateOnly, day); err != nil {
		return err
	}
	if category < 0 || category > 1 || uri == "" {
		return errors.New("invalid activity track")
	}
	id := sha256.Sum256([]byte(day + "\x00" + uri))
	_, err := u.db.Exec(`INSERT INTO use_tracks VALUES(?,?,?,1)
 ON CONFLICT(day,category,track) DO UPDATE SET plays=plays+1`, day, category, id[:])
	return err
}

func (u *Usage) Activity(day string) (ActivityDay, error) {
	var d ActivityDay
	if _, err := time.Parse(time.DateOnly, day); err != nil {
		return d, err
	}
	rows, err := u.db.Query(`SELECT 0,hour,ms,0 FROM use_hours WHERE day=?
 UNION ALL SELECT 1,category,count(*),sum(plays) FROM use_tracks WHERE day=? GROUP BY category`, day, day)
	if err != nil {
		return d, err
	}
	defer rows.Close()
	for rows.Next() {
		var kind, i int
		var count, plays int64
		if err = rows.Scan(&kind, &i, &count, &plays); err != nil {
			return d, err
		}
		if kind == 0 && i >= 0 && i < len(d.Hours) {
			d.Hours[i] = count
		} else if kind == 1 && i >= 0 && i < len(d.Tracks) {
			d.Tracks[i], d.Plays[i] = count, plays
		}
	}
	return d, rows.Err()
}
