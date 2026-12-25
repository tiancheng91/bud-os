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
