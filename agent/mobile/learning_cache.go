package mobile

import (
	"bud/config"
	"context"
	"crypto/sha256"
	"encoding/binary"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

const (
	lessonBudget = 100 << 20
	lessonChunk  = 128 << 10
	lessonFolder = "lessons-v1"
)

// One private pool per app process. Access timestamps are persisted by the
// filesystem; a hit requires no index scan, database or periodic cleanup job.
var lessons = struct {
	mu         sync.Mutex
	pending    map[string]chan struct{}
	generation atomic.Uint64
}{pending: make(map[string]chan struct{})}

func lessonPath(dir string, v config.Target, text string) string {
	key := sha256.Sum256([]byte(strings.Join([]string{v.Provider, v.Protocol, v.URL, v.Model, v.Voice, text}, "\x00")))
	return filepath.Join(dir, lessonFolder, fmt.Sprintf("%x.pcm", key[:16]))
}

// ClearLessonCache invalidates unfinished writes too. Playback may finish on
// an already open descriptor but cannot repopulate the cleared pool.
func ClearLessonCache(dir string) error {
	if !filepath.IsAbs(dir) {
		return invalid
	}
	lessons.mu.Lock()
	defer lessons.mu.Unlock()
	lessons.generation.Add(1)
	return os.RemoveAll(filepath.Join(dir, lessonFolder))
}

// LessonCacheBytes returns bytes on disk, including in-progress writes.
func LessonCacheBytes(dir string) int64 {
	if !filepath.IsAbs(dir) {
		return 0
	}
	lessons.mu.Lock()
	defer lessons.mu.Unlock()
	used, _, _ := scanLessons(filepath.Join(dir, lessonFolder))
	return used
}

// Caller holds lessons.mu. Orphaned temporary files from a process kill are
// discarded here. Active writers count against the same hard cap as hits.
func scanLessons(dir string) (int64, []os.FileInfo, error) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return 0, nil, err
	}
	var used int64
	var clips []os.FileInfo
	for _, entry := range entries {
		name := entry.Name()
		if strings.HasSuffix(name, ".part") {
			path := filepath.Join(dir, name)
			if lessons.pending[strings.TrimSuffix(path, ".part")] == nil && os.Remove(path) == nil {
				continue
			}
		}
		info, err := entry.Info()
		if err != nil {
			return 0, nil, err
		}
		used += info.Size()
		if info.Mode().IsRegular() && strings.HasSuffix(name, ".pcm") {
			clips = append(clips, info)
		}
	}
	return used, clips, nil
}

func makeLessonSpace(dir string, need int64) error {
	used, clips, err := scanLessons(dir)
	if err != nil || used+need <= lessonBudget {
		return err
	}
	sort.Slice(clips, func(i, j int) bool { return clips[i].ModTime().Before(clips[j].ModTime()) })
	for _, clip := range clips {
		if os.Remove(filepath.Join(dir, clip.Name())) == nil {
			used -= clip.Size()
			if used+need <= lessonBudget {
				return nil
			}
		}
	}
	return invalid
}

// A size prefix catches truncated files before playback. Atomic rename keeps
// incomplete HTTP bodies invisible to readers.
func openLesson(path string) *os.File {
	f, err := os.Open(path)
	if err != nil {
		return nil
	}
	var n uint32
	info, err := f.Stat()
	if err != nil || !info.Mode().IsRegular() || binary.Read(f, binary.LittleEndian, &n) != nil ||
		n == 0 || n%2 != 0 || n > 48000*60 || int64(n)+4 != info.Size() {
		f.Close()
		_ = os.Remove(path)
		return nil
	}
	now := time.Now()
	_ = os.Chtimes(path, now, now)
	return f
}

func replayLesson(f *os.File, emit func([]byte) error) error {
	for {
		// Callbacks are allowed to retain PCM after returning.
		b := make([]byte, 8192)
		n, err := io.ReadFull(f, b)
		if err != nil && err != io.EOF && err != io.ErrUnexpectedEOF {
			return err
		}
		if n > 0 {
			if e := emit(b[:n]); e != nil {
				return e
			}
		}
		if err != nil {
			return nil
		}
	}
}

type lessonWriter struct {
	path       string
	generation uint64
	file       *os.File
}

func (w *lessonWriter) Write(block []byte) (int, error) {
	lessons.mu.Lock()
	defer lessons.mu.Unlock()
	if lessons.generation.Load() != w.generation {
		return 0, stale
	}
	dir := filepath.Dir(w.path)
	if w.file == nil {
		if err := os.MkdirAll(dir, 0700); err != nil {
			return 0, err
		}
		f, err := os.OpenFile(w.path+".part", os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0600)
		if err != nil {
			return 0, err
		}
		w.file = f
	}
	if err := makeLessonSpace(dir, int64(len(block))); err != nil {
		return 0, err
	}
	return w.file.Write(block)
}

func (w *lessonWriter) commit(ctx context.Context) {
	lessons.mu.Lock()
	defer lessons.mu.Unlock()
	size, err := w.file.Seek(0, io.SeekCurrent)
	if err != nil || size <= 4 || size%2 != 0 || w.generation != lessons.generation.Load() {
		return
	}
	var header [4]byte
	binary.LittleEndian.PutUint32(header[:], uint32(size-4))
	if _, err := w.file.WriteAt(header[:], 0); err != nil {
		return
	}
	err = w.file.Close()
	if err == nil && ctx.Err() == nil && os.Rename(w.path+".part", w.path) == nil {
		w.file = nil
	}
}

func (w *lessonWriter) close() {
	if w.file != nil {
		lessons.mu.Lock()
		defer lessons.mu.Unlock()
		w.file.Close()
		_ = os.Remove(w.path + ".part")
	}
}
