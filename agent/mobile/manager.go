package mobile

import "bud/transfer"

// Management is structurally separate from the agent and is never an LLM tool.
type MediaStore interface {
	Catalog() string
	ImportFile(temporary, category, name string) bool
}
type Manager struct{ server *transfer.Server }

func OpenManager(ip, cache string, store MediaStore) (*Manager, error) {
	s, err := transfer.Start(ip, cache, store)
	if err != nil {
		return nil, err
	}
	return &Manager{server: s}, nil
}
func (m *Manager) Address() string { return m.server.Address() }
func (m *Manager) Code() string    { return m.server.Code() }
func (m *Manager) Active() bool    { return m.server.Active() }
func (m *Manager) Close()          { m.server.Close() }

type KeySetup struct{ server *transfer.Server }

func OpenKeySetup(ip string) (*KeySetup, error) {
	s, err := transfer.StartKey(ip)
	if err != nil {
		return nil, err
	}
	return &KeySetup{server: s}, nil
}

func (m *KeySetup) Address() string     { return m.server.Address() }
func (m *KeySetup) Code() string        { return m.server.Code() }
func (m *KeySetup) Active() bool        { return m.server.Active() }
func (m *KeySetup) Close()              { m.server.Close() }
func (m *KeySetup) QrImage() ([]byte, error) { return m.server.QR() }
func (m *KeySetup) Take() []byte        { return m.server.TakeKey() }
