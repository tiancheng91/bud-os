package transfer

import (
	"crypto/rand"
	_ "embed"
	"io"
	"net/http"
	"sync"

	qrcode "github.com/skip2/go-qrcode"
	"golang.org/x/crypto/nacl/box"
)

//go:embed key.html
var keyPage []byte

//go:embed key.js
var keyScript []byte

// TweetNaCl.js 1.0.3, unmodified npm distribution. See TweetNaCl-LICENSE.
//go:embed nacl-fast.min.js
var naclScript []byte

type keySession struct {
	public, private *[32]byte
	mu              sync.Mutex
	pending         []byte
	submitted       bool
}

func newKeySession() (*keySession, error) {
	pub, priv, err := box.GenerateKey(rand.Reader)
	return &keySession{public: pub, private: priv}, err
}

func StartKey(ip string) (*Server, error) {
	k, err := newKeySession()
	if err != nil {
		return nil, err
	}
	return listen(ip, "", nil, k)
}

func (s *Server) QR() ([]byte, error) {
	return qrcode.Encode(s.Address(), qrcode.Medium, 264)
}

func (k *keySession) page(w http.ResponseWriter, path string) {
	switch path {
	case "/":
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Write(keyPage)
	case "/key.js", "/nacl.js":
		w.Header().Set("Content-Type", "text/javascript; charset=utf-8")
		if path == "/key.js" {
			w.Write(keyScript)
		} else {
			w.Write(naclScript)
		}
	case "/transfer.css":
		w.Header().Set("Content-Type", "text/css; charset=utf-8")
		w.Write(css)
	case "/public":
		w.Header().Set("Content-Type", "application/octet-stream")
		w.Write(k.public[:])
	default:
		w.WriteHeader(404)
	}
}

func (s *Server) receiveKey(w http.ResponseWriter, r *http.Request) {
	if r.URL.Path != "/key" {
		w.WriteHeader(404)
		return
	}
	if r.Header.Get("Origin") != s.Address() || r.Header.Get("Content-Type") != "application/octet-stream" {
		w.WriteHeader(403)
		return
	}
	// Browser ephemeral public key || nonce || authenticated ciphertext.
	const overhead = 32 + 24 + box.Overhead
	buf, err := io.ReadAll(http.MaxBytesReader(w, r.Body, overhead+1024))
	if err != nil || len(buf) < overhead+12 {
		w.WriteHeader(400)
		return
	}
	k := s.setup
	key, ok := box.Open(nil, buf[56:], (*[24]byte)(buf[32:56]), (*[32]byte)(buf[:32]), k.private)
	if !ok {
		w.WriteHeader(400)
		return
	}
	for _, b := range key {
		if b < 33 || b > 126 {
			clear(key)
			w.WriteHeader(400)
			return
		}
	}
	k.mu.Lock()
	defer k.mu.Unlock()
	if k.submitted || !s.Active() || r.Context().Err() != nil {
		clear(key)
		w.WriteHeader(409)
		return
	}
	k.submitted, k.pending = true, key
	w.WriteHeader(http.StatusAccepted)
}

// TakeKey transfers ownership once, exclusively to the local parent UI.
func (s *Server) TakeKey() []byte {
	k := s.setup
	k.mu.Lock()
	defer k.mu.Unlock()
	key := k.pending
	k.pending = nil
	return key
}
