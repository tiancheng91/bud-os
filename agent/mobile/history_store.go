package mobile

import "bud/storage"

// HistoryStore is separate from the assistant's in-memory dialogue context.
type HistoryStore struct{ history *storage.History }

// SealedTurns returns binary records without a JSON/base64 round trip.
type SealedTurns struct{ rows []storage.SealedTurn }

func OpenHistoryStore(path string) (*HistoryStore, error) {
	history, err := storage.OpenHistory(path)
	if err != nil {
		return nil, err
	}
	return &HistoryStore{history: history}, nil
}

func (h *HistoryStore) Append(day string, sealed []byte) error {
	return h.history.Append(day, sealed)
}
func (h *HistoryStore) Clear() error                      { return h.history.Clear() }
func (h *HistoryStore) Close() error                      { return h.history.Close() }
func (h *HistoryStore) Prune(today string) error          { return h.history.Prune(today) }
func (h *HistoryStore) SetDay(id int64, day string) error { return h.history.SetDay(id, day) }

func (h *HistoryStore) Legacy() (*SealedTurns, error) {
	rows, err := h.history.Legacy()
	if err != nil {
		return nil, err
	}
	return &SealedTurns{rows: rows}, nil
}

func (h *HistoryStore) Page(today, day string, before int64) (*SealedTurns, error) {
	rows, err := h.history.Page(today, day, before)
	if err != nil {
		return nil, err
	}
	return &SealedTurns{rows: rows}, nil
}

func (t *SealedTurns) RowId(index int32) (int64, error) {
	if index < 0 || int(index) >= len(t.rows) {
		return 0, invalid
	}
	return t.rows[index].ID, nil
}

func (t *SealedTurns) Size() int32 { return int32(len(t.rows)) }

func (t *SealedTurns) At(index int32) ([]byte, error) {
	if index < 0 || int(index) >= len(t.rows) {
		return nil, invalid
	}
	return t.rows[index].Data, nil
}

func (h *HistoryStore) AppendText(day, text string) error {
	return h.history.AppendText(day, text)
}

func (t *SealedTurns) IsText(index int32) bool {
	return index >= 0 && int(index) < len(t.rows) && t.rows[index].Text
}
