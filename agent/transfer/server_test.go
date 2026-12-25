package transfer

import (
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

type stub struct{ n atomic.Int32 }

func (*stub) Catalog() string { return `["摇篮曲"]` }
func (x *stub) ImportFile(p, c, name string) bool {
	b, _ := os.ReadFile(p)
	if string(b) != "fixture" || c != "kids" || name != "儿歌.mp3" {
		return false
	}
	x.n.Add(1)
	return true
}
func TestWiFiGate(t *testing.T) {
	d := t.TempDir()
	x := &stub{}
	if _, e := Start("0.0.0.0", d, x); e == nil {
		t.Fatal("public bind")
	}
	l, e := net.Listen("tcp4", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	s, e := start(l, d, x)
	if e != nil {
		t.Fatal(e)
	}
	defer s.Close()
	if len(s.Code()) != 4 || strings.Trim(s.Code(), "0123456789") != "" {
		t.Fatal("expected four decimal digits")
	}
	send := func(route, code, name, origin string, want int, folder ...string) {
		t.Helper()
		r, _ := http.NewRequest("POST", s.Address()+route, strings.NewReader("fixture"))
		r.Header.Set("X-Bud-Code", code)
		r.Header.Set("X-Bud-Category", "kids")
		r.Header.Set("X-Bud-Name", url.PathEscape(name))
		r.Header.Set("Origin", origin)
		if len(folder) != 0 {
			r.Header.Set("X-Bud-Folder", folder[0])
		}
		res, e := http.DefaultClient.Do(r)
		if e != nil {
			t.Fatal(e)
		}
		defer res.Body.Close()
		b, _ := io.ReadAll(res.Body)
		if res.StatusCode != want {
			t.Error(route, res.StatusCode, want)
		}
		if want == 200 && !strings.Contains(string(b), "摇篮曲") {
			t.Error("list")
		}
	}
	send("/list", "", "", "", 403)
	send("/list", s.Code(), "", "https://other.invalid", 403)
	send("/list", s.Code(), "", s.Address(), 200)
	send("/upload", s.Code(), "../file.mp3", "", 400)
	send("/upload", s.Code(), "a.apk", "", 400)
	for _, f := range []string{"%2e%2e%2Fx", "album%2f%2fpart", "a%5Cb", "%zz"} {
		send("/upload", s.Code(), "儿歌.mp3", "", 400, f)
	}
	send("/upload", s.Code(), "儿歌.mp3", s.Address(), 201)
	send("/delete", s.Code(), "", "", 404)
	files, _ := os.ReadDir(d)
	if len(files) > 0 || x.n.Load() != 1 {
		t.Fatal("unexpected write")
	}
	for i := 0; i < 4; i++ {
		send("/list", "wrong", "", "", 403)
	}
	for i := 0; i < 100 && s.Active(); i++ {
		time.Sleep(time.Millisecond)
	}
	if s.Active() {
		t.Fatal("not locked")
	}
}

func TestFolders(t *testing.T) {
	for _, good := range []string{"", "专辑/小兔子的歌", "摇篮曲 01", "100% 喜欢", "a/b/c/d/e/f/g/h"} {
		if !validFolder(good) {
			t.Errorf("rejected %s", good)
		}
	}
	for _, bad := range []string{".", "..", "../x", "a//b", "a/../b", "c:\\abc", "a/", "/abc", "x/.hidden", "\x00", "a/b/c/d/e/f/g/h/i", strings.Repeat("歌", 61), "foo/bar\u202e", "a/ b"} {
		if validFolder(bad) {
			t.Errorf("accepted %q", bad)
		}
	}
}

// The browser test starts the real HTTP gate with this loopback-only storage fixture.
type testStore struct {
	names   []string
	retried bool
}

func (s *testStore) Catalog() string { b, _ := json.Marshal(s.names); return string(b) }
func (s *testStore) ImportFile(path, category, name string) bool {
	st, err := os.Stat(path)
	if err != nil || st.Size() == 0 {
		return false
	}
	if name == "retry.mp3" && !s.retried {
		s.retried = true
		return false
	}
	s.names = append(s.names, category+"/"+name)
	return true
}

func TestBrowserServer(t *testing.T) {
	dest := os.Getenv("BUD_BROWSER_FIXTURE")
	if dest == "" {
		t.Skip("optional local browser test")
	}
	l, e := net.Listen("tcp4", "127.0.0.1:0")
	if e != nil {
		t.Fatal(e)
	}
	srv, e := start(l, t.TempDir(), &testStore{names: []string{"儿歌 · 测试曲目"}})
	if e != nil {
		t.Fatal(e)
	}
	defer srv.Close()
	if e = os.WriteFile(dest, []byte(srv.Address()+" "+srv.Code()), 0600); e != nil {
		t.Fatal(e)
	}
	timeout := time.After(90 * time.Second)
	for {
		if _, e := os.Stat(dest); os.IsNotExist(e) {
			return
		}
		select {
		case <-timeout:
			t.Fatal("missing browser test shutdown")
		case <-time.After(150 * time.Millisecond):
		}
	}
}
