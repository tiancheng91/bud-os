package providers

import (
	"bud/config"
	"context"
	"encoding/json"
	"github.com/coder/websocket"
	"net/http"
	"strings"
	"sync"
)

// Paired 2pass adapter contract: zero-based segment IDs, monotone revisions,
// explicit end + segment_count. Vanilla online is_final is never sufficient.
type TwoPass struct {
	config.Target
	Transport http.RoundTripper
}
type segment struct {
	Revision int
	Text     string
}
type stream struct {
	mu       sync.Mutex
	ctx      context.Context
	stop     context.CancelFunc
	conn     *websocket.Conn
	sent     int
	finished bool
}
type packet struct {
	Name     string `json:"wav_name"`
	Mode     string `json:"mode"`
	Text     string `json:"text"`
	Index    *int   `json:"segment_id"`
	Revision int    `json:"revision"`
	End      bool   `json:"end"`
	Count    int    `json:"segment_count"`
}

func (t TwoPass) Open(parent context.Context, id string, emit func(ASREvent)) (ASRStream, error) {
	ctx, stop := context.WithCancel(parent)
	c, _, e := websocket.Dial(ctx, t.URL, &websocket.DialOptions{HTTPClient: client(t.Transport), HTTPHeader: http.Header{"Authorization": {"Bearer " + t.Token}}})
	if e != nil {
		stop()
		return nil, e
	}
	c.SetReadLimit(8192)
	s := &stream{ctx: ctx, stop: stop, conn: c}
	data, _ := json.Marshal(map[string]any{"mode": "2pass", "wav_name": id, "is_speaking": true, "wav_format": "pcm", "audio_fs": 16000, "chunk_size": t.Chunk, "itn": true})
	if e = c.Write(ctx, websocket.MessageText, data); e != nil {
		s.Cancel()
		return nil, e
	}
	go s.receive(id, emit)
	return s, nil
}
func (s *stream) Cancel() { s.stop(); s.conn.CloseNow() }
func (s *stream) PushPCM(b []byte) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.finished || len(b) == 0 || len(b)%640 != 0 || s.sent+len(b) > MaxPCM {
		return ErrProtocol
	}
	s.sent += len(b)
	return s.conn.Write(s.ctx, websocket.MessageBinary, b)
}
func (s *stream) FinishInput() error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.finished || s.sent == 0 {
		return ErrProtocol
	}
	s.finished = true
	return s.conn.Write(s.ctx, websocket.MessageText, []byte(`{"is_speaking":false}`))
}
func (s *stream) receive(id string, emit func(ASREvent)) {
	defer s.Cancel()
	var seq int64
	send := func(k, v string) {
		seq++
		if s.ctx.Err() == nil {
			emit(ASREvent{id, seq, k, v})
		}
	}
	parts := map[int]segment{}
	for {
		kind, b, e := s.conn.Read(s.ctx)
		var p packet
		if e != nil || kind != websocket.MessageText || json.Unmarshal(b, &p) != nil || p.Name != id {
			break
		}
		if p.Mode == "2pass-online" {
			send("partial", p.Text)
			continue
		}
		if p.Mode == "2pass-offline" {
			if p.Index == nil || *p.Index < 0 || *p.Index >= 64 || p.Revision < 0 || len(p.Text) > 2048 {
				break
			}
			i := *p.Index
			old, seen := parts[i]
			if seen && p.Revision == old.Revision && old.Text != p.Text {
				break
			}
			if !seen || p.Revision > old.Revision {
				parts[i] = segment{p.Revision, p.Text}
				send("corrected", p.Text)
			}
		} else if p.Mode != "end" || !p.End {
			break
		}
		if !p.End {
			continue
		}
		s.mu.Lock()
		done := s.finished
		s.mu.Unlock()
		if !done || p.Count != len(parts) || p.Count == 0 {
			break
		}
		var all strings.Builder
		for i := 0; i < p.Count; i++ {
			v, ok := parts[i]
			if !ok {
				send("error", "")
				return
			}
			all.WriteString(v.Text)
		}
		send("final", all.String())
		return
	}
	send("error", "")
}
