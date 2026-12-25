package mobile

import "bud/storage"

// HistoryStore is separate from the assistant's in-memory dialogue context.
type HistoryStore struct{ history *storage.History }

// SealedTurns returns binary records without a JSON/base64 round trip.
type SealedTurns struct{ rows [][]byte }

func OpenHistoryStore(path string) (*HistoryStore, error) {
	history, err := storage.OpenHistory(path)
	if err != nil {
		return nil, err
	}
	return &HistoryStore{history: history}, nil
}

func (h *HistoryStore) Append(sealed []byte) error { return h.history.Append(sealed) }
func (h *HistoryStore) Clear() error               { return h.history.Clear() }
func (h *HistoryStore) Close() error               { return h.history.Close() }

func (h *HistoryStore) Recent() (*SealedTurns, error) {
	rows, err := h.history.Recent()
	if err != nil {
		return nil, err
	}
	return &SealedTurns{rows: rows}, nil
}

func (t *SealedTurns) Size() int32 { return int32(len(t.rows)) }

func (t *SealedTurns) At(index int32) ([]byte, error) {
	if index < 0 || int(index) >= len(t.rows) {
		return nil, invalid
	}
	return t.rows[index], nil
}
