package transfer

import (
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
	send := func(route, code, name, origin string, want int) {
		t.Helper()
		r, _ := http.NewRequest("POST", s.Address()+route, strings.NewReader("fixture"))
		r.Header.Set("X-Bud-Code", code)
		r.Header.Set("X-Bud-Category", "kids")
		r.Header.Set("X-Bud-Name", url.PathEscape(name))
		r.Header.Set("Origin", origin)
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
