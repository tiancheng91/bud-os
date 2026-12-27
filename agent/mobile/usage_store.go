package mobile

import (
	"bud/storage"
	"encoding/json"
)

// UsageStore is shared across chat, lesson, reminder and story engines.
type UsageStore struct{ usage *storage.Usage }

func OpenUsageStore(path string) (*UsageStore, error) {
	u, err := storage.OpenUsage(path)
	if err != nil {
		return nil, err
	}
	return &UsageStore{usage: u}, nil
}

func (s *UsageStore) Add(day, kind string, units, cached, output int64) error {
	return s.usage.Add(day, kind, units, cached, output)
}

func (s *UsageStore) Recent(today string) (string, error) {
	days, err := s.usage.Recent(today)
	if err != nil {
		return "", err
	}
	data, err := json.Marshal(days)
	return string(data), err
}

func (s *UsageStore) Close() error { return s.usage.Close() }

func (s *UsageStore) AddTime(day string, hour, ms int64) error {
	return s.usage.AddTime(day, hour, ms)
}

func (s *UsageStore) StartTrack(day string, category int64, uri string) error {
	return s.usage.StartTrack(day, category, uri)
}

func (s *UsageStore) Activity(day string) (string, error) {
	d, err := s.usage.Activity(day)
	if err != nil {
		return "", err
	}
	data, err := json.Marshal(d)
	return string(data), err
}
