package mobile

import (
	"bud/catalog"
	"encoding/json"
)

// CatalogStore handles device-private catalog data without a model or network.
type CatalogStore struct{ store *catalog.Store }
type CatalogScan struct{ scan *catalog.Scan }

func OpenCatalog(path, version string) (*CatalogStore, error) {
	db, err := catalog.Open(path, version)
	if err != nil {
		return nil, err
	}
	return &CatalogStore{store: db}, nil
}
func (c *CatalogStore) Close() error                    { return c.store.Close() }
func (c *CatalogStore) Save(uri string, ms int32) error { return c.store.Save(uri, int64(ms)) }
func (c *CatalogStore) Position(uri string) (int32, error) {
	ms, err := c.store.Position(uri)
	return int32(ms), err
}
func (c *CatalogStore) Favorite(uri string, favorite bool) error {
	return c.store.Favorite(uri, favorite)
}
func (c *CatalogStore) RecordPlay(uri string, skipped bool, now int64) error {
	return c.store.RecordPlay(uri, skipped, now)
}
func (c *CatalogStore) Remove(uri string) error       { return c.store.Remove(uri) }
func (c *CatalogStore) ClearHistory(uri string) error { return c.store.ClearHistory(uri) }
func (c *CatalogStore) Upsert(row string) error {
	var v catalog.Item
	if len(row) > 65536 || json.Unmarshal([]byte(row), &v) != nil {
		return invalid
	}
	return c.store.Upsert(v)
}
func (c *CatalogStore) SetTags(uri, raw string, automatic bool) error {
	var t catalog.Tags
	if len(raw) > 32768 || json.Unmarshal([]byte(raw), &t) != nil {
		return invalid
	}
	if automatic {
		return c.store.Suggest(uri, t)
	}
	return c.store.Edit(uri, t)
}
func (c *CatalogStore) TagNext(after string) (string, error) { return c.store.TagNext(after) }
func catalogJSON(rows any, err error) (string, error) {
	if err != nil {
		return "", err
	}
	b, err := json.Marshal(rows)
	return string(b), err
}
func (c *CatalogStore) Songs(after string) (string, error) { return catalogJSON(c.store.Songs(after)) }
func (c *CatalogStore) History(after string) (string, error) {
	return catalogJSON(c.store.History(after))
}
func (c *CatalogStore) Begin(category int32) (*CatalogScan, error) {
	scan, err := c.store.Begin(int(category))
	if err != nil {
		return nil, err
	}
	return &CatalogScan{scan: scan}, nil
}
func (s *CatalogScan) Changed(batch string) (string, error) {
	var rows []catalog.Stamp
	if len(batch) > 512<<10 || json.Unmarshal([]byte(batch), &rows) != nil {
		return "", invalid
	}
	return catalogJSON(s.scan.Changed(rows))
}
func (s *CatalogScan) Stage(batch string) error {
	var rows []catalog.Item
	if len(batch) > 512<<10 || json.Unmarshal([]byte(batch), &rows) != nil {
		return invalid
	}
	return s.scan.Stage(rows)
}
func (s *CatalogScan) Commit() error { return s.scan.Commit() }
func (s *CatalogScan) Abort()        { s.scan.Abort() }
