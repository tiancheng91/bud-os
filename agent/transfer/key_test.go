package transfer

import (
	"bytes"
	"crypto/rand"
	"io"
	"net"
	"net/http"
	"testing"

	"golang.org/x/crypto/nacl/box"
)

func TestKeySetup(t *testing.T) {
	k, err := newKeySession()
	if err != nil {
		t.Fatal(err)
	}
	l, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	s, err := startSession(l, "", nil, k)
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	if data, err := s.QR(); err != nil || !bytes.HasPrefix(data, []byte("\x89PNG")) || len(s.Code()) != 6 {
		t.Fatal("invalid pairing image or code")
	}
	get, err := http.Get(s.Address() + "/public")
	if err != nil {
		t.Fatal(err)
	}
	pub, err := io.ReadAll(get.Body)
	get.Body.Close()
	if err != nil || !bytes.Equal(pub, k.public[:]) {
		t.Fatal("session public key")
	}
	post := func(path, code string, body []byte, want int) {
		t.Helper()
		r, _ := http.NewRequest("POST", s.Address()+path, bytes.NewReader(body))
		r.Header.Set("Origin", s.Address())
		r.Header.Set("Content-Type", "application/octet-stream")
		r.Header.Set("X-Bud-Code", code)
		res, err := http.DefaultClient.Do(r)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		if res.StatusCode != want || res.Header.Get("Cache-Control") != "no-store" {
			t.Fatalf("%s got %d, want %d", path, res.StatusCode, want)
		}
	}
	client, priv, err := box.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	var nonce [24]byte
	rand.Read(nonce[:])
	fixture := []byte("test-fixture-only")
	data := box.Seal(append(client[:], nonce[:]...), fixture, &nonce, (*[32]byte)(pub), priv)
	post("/list", s.Code(), nil, 404)
	post("/upload", s.Code(), nil, 404)
	post("/key", "bad", data, 403)
	post("/key", s.Code(), fixture, 400)
	post("/key", s.Code(), make([]byte, 1200), 400)
	post("/key", s.Code(), make([]byte, len(data)), 400)
	if s.TakeKey() != nil {
		t.Fatal("accepted invalid key")
	}
	post("/key", s.Code(), data, 202)
	if !bytes.Equal(s.TakeKey(), fixture) || s.TakeKey() != nil {
		t.Fatal("expected exactly one local delivery")
	}
	post("/key", s.Code(), data, 409)
	s.Close()
	if s.Active() {
		t.Fatal("still active")
	}
}
