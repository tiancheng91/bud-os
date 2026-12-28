// Package transfer serves a short-lived, parent-enabled Wi-Fi upload page.
// Clients can only name validated relative components under a chosen category.
package transfer

import (
	"context"
	"crypto/rand"
	"crypto/subtle"
	_ "embed"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

//go:embed index.html
var page []byte

//go:embed transfer.css
var css []byte

//go:embed transfer.js
var script []byte

type Store interface {
	Catalog() string
	ImportFile(temporary, category, name string) bool
}
type Server struct {
	srv               *http.Server
	code, host, cache string
	store             Store
	setup             *keySession
	failures          atomic.Int32
	closed            atomic.Bool
	gate              chan struct{}
	timer             *time.Timer
	once              sync.Once
}

const maxSize = 128 << 20

func Start(ip, cache string, store Store) (*Server, error) {
	if store == nil {
		return nil, errors.New("missing media store")
	}
	return listen(ip, cache, store, nil)
}

func listen(ip, cache string, store Store, setup *keySession) (*Server, error) {
	a, err := netip.ParseAddr(ip)
	if err != nil || !a.Is4() || !a.IsPrivate() {
		return nil, errors.New("private Wi-Fi address required")
	}
	l, err := net.Listen("tcp4", net.JoinHostPort(ip, "0"))
	if err != nil {
		return nil, err
	}
	return startSession(l, cache, store, setup)
}
func start(l net.Listener, cache string, store Store) (*Server, error) {
	return startSession(l, cache, store, nil)
}

func startSession(l net.Listener, cache string, store Store, setup *keySession) (*Server, error) {
	digits, limit := 4, int64(10000)
	if setup != nil {
		digits, limit = 6, 1000000
	}
	v, err := rand.Int(rand.Reader, big.NewInt(limit))
	if err != nil {
		l.Close()
		return nil, err
	}
	s := &Server{code: fmt.Sprintf("%0*d", digits, v), setup: setup, host: l.Addr().String(), cache: cache, store: store, gate: make(chan struct{}, 1)}
	s.srv = &http.Server{Handler: s, ReadHeaderTimeout: 4 * time.Second, ReadTimeout: 2 * time.Minute, WriteTimeout: 150 * time.Second, IdleTimeout: 5 * time.Second, MaxHeaderBytes: 8192}
	if setup != nil {
		s.srv.ReadTimeout = 8 * time.Second
	}
	s.timer = time.AfterFunc(5*time.Minute, s.Close)
	go s.srv.Serve(l)
	return s, nil
}
func (s *Server) Address() string { return "http://" + s.host }
func (s *Server) Code() string    { return s.code }
func (s *Server) Active() bool    { return !s.closed.Load() }
func (s *Server) Close() {
	s.once.Do(func() {
		s.closed.Store(true)
		s.timer.Stop()
		s.srv.Close()
		if s.setup != nil {
			s.setup.mu.Lock()
			clear(s.setup.pending)
			s.setup.pending = nil
			s.setup.mu.Unlock()
		}
	})
}
func (s *Server) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("Content-Security-Policy", "default-src 'none'; connect-src 'self'; script-src 'self'; style-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
	peer, err := netip.ParseAddrPort(r.RemoteAddr)
	if s.closed.Load() || err != nil || (!peer.Addr().IsPrivate() && !peer.Addr().IsLoopback()) || r.Host != s.host || r.URL.RawQuery != "" {
		w.WriteHeader(403)
		return
	}
	if origin := r.Header.Get("Origin"); origin != "" && origin != s.Address() {
		w.WriteHeader(403)
		return
	}
	if r.Method == "GET" {
		if s.setup != nil {
			s.setup.page(w, r.URL.Path)
			return
		}
		switch r.URL.Path {
		case "/":
			w.Header().Set("Content-Type", "text/html; charset=utf-8")
			w.Write(page)
		case "/transfer.css":
			w.Header().Set("Content-Type", "text/css; charset=utf-8")
			w.Write(css)
		case "/transfer.js":
			w.Header().Set("Content-Type", "text/javascript; charset=utf-8")
			w.Write(script)
		default:
			w.WriteHeader(404)
		}
		return
	}
	if r.Method != "POST" {
		w.WriteHeader(405)
		return
	}
	if subtle.ConstantTimeCompare([]byte(r.Header.Get("X-Bud-Code")), []byte(s.code)) != 1 {
		w.WriteHeader(403)
		if s.failures.Add(1) == 5 {
			// Revoke immediately but let net/http finish writing this 403.
			s.closed.Store(true)
			go func() {
				ctx, cancel := context.WithTimeout(context.Background(), time.Second)
				defer cancel()
				_ = s.srv.Shutdown(ctx)
				s.Close()
			}()
		}
		return
	}
	select {
	case s.gate <- struct{}{}:
		defer func() { <-s.gate }()
	default:
		w.WriteHeader(429)
		return
	}
	if s.setup != nil {
		s.receiveKey(w, r)
		return
	}
	switch r.URL.Path {
	case "/list":
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		io.WriteString(w, s.store.Catalog())
	case "/upload":
		cat := r.Header.Get("X-Bud-Category")
		name, e := url.PathUnescape(r.Header.Get("X-Bud-Name"))
		folder, folderErr := url.PathUnescape(r.Header.Get("X-Bud-Folder"))
		if e != nil || folderErr != nil || !validFolder(folder) || !valid(name) || (cat != "kids" && cat != "music" && cat != "story") {
			w.WriteHeader(400)
			return
		}
		if r.ContentLength <= 0 || r.ContentLength > maxSize {
			w.WriteHeader(413)
			return
		}
		f, e := os.CreateTemp(s.cache, "bud-import-*")
		if e != nil {
			w.WriteHeader(507)
			return
		}
		defer os.Remove(f.Name())
		n, e := io.Copy(f, http.MaxBytesReader(w, r.Body, maxSize))
		closed := f.Close()
		if e != nil || closed != nil || n != r.ContentLength || s.closed.Load() || r.Context().Err() != nil {
			w.WriteHeader(400)
			return
		}
		if folder != "" {
			name = folder + "/" + name
		}
		if !s.store.ImportFile(f.Name(), cat, name) {
			w.WriteHeader(409)
			return
		}
		w.WriteHeader(201)
	default:
		w.WriteHeader(404)
	}
}

// Keep X-Bud-Name a basename even for older clients. Decode the folder
// separately, exactly once, without cleaning or normalizing traversal.
func validFolder(folder string) bool {
	if folder == "" {
		return true
	}
	if len(folder) > 1024 || strings.Count(folder, "/") >= 8 {
		return false
	}
	for _, name := range strings.Split(folder, "/") {
		if !component(name) {
			return false
		}
	}
	return true
}
func component(name string) bool {
	if len(name) == 0 || len(name) > 180 || strings.HasPrefix(name, ".") || strings.TrimSpace(name) != name || strings.ContainsAny(name, "/\\:") || strings.Contains(name, "..") {
		return false
	}
	for _, r := range name {
		if r < 32 || r == 127 || r == '\u202e' || r == '\ufffd' {
			return false
		}
	}
	return true
}
func valid(name string) bool {
	if len(name) < 5 || !component(name) {
		return false
	}
	switch strings.ToLower(filepath.Ext(name)) {
	case ".mp3", ".flac", ".m4a", ".ogg", ".wav":
		return true
	}
	return false
}
