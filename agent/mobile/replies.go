package mobile

import (
	"bud/config"
	"bud/providers"
	"context"
	"math/rand/v2"
	"os"
	"path/filepath"
	"time"
)

// Fixed, public utterances only. The parent preview never accepts free text.
const (
	wakeIndex = iota
	wakeHere
	wakeComing
	playIndex
	playOK
	emptyIndex
	ambiguousIndex
	failedIndex
	deniedIndex
	savedIndex
	cancelledIndex
)

var phrases = [...]string{"在呀", "我在", "来了", "好的", "好嘞", "曲库里还没找到呢", "有几首重名", "这首暂时放不了哦", "现在还调不了呢", "记好啦", "取消啦"}

func ReplyCount() int32 { return int32(len(phrases)) }
func ReplyText(index int32, cheerful bool) string {
	if index < 0 || index >= ReplyCount() {
		return ""
	}
	if cheerful && (index <= playOK || index >= savedIndex) {
		return phrases[index] + "！"
	}
	return phrases[index] + "。"
}

// Pick uniformly from all alternatives except that category's previous choice.
func (e *Engine) nextReply(wake bool) string {
	e.mu.Lock()
	defer e.mu.Unlock()
	first, n, last := int32(playIndex), int32(2), &e.lastPlay
	if wake {
		first, n, last = wakeIndex, 3, &e.lastWake
	}
	if !e.varied {
		if wake {
			return ReplyText(wakeHere, e.cheerful)
		}
		return ReplyText(playIndex, e.cheerful)
	}
	pick := rand.Int32N(n)
	if *last > 0 {
		pick = rand.Int32N(n - 1)
		if pick >= *last-1 {
			pick++
		}
	}
	*last = pick + 1
	return ReplyText(first+pick, e.cheerful)
}

func (e *Engine) SetReplyStyle(cheerful, varied bool) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.closed || e.last != 0 || e.current != nil {
		return stale
	}
	e.cheerful, e.varied = cheerful, varied
	return nil
}

// ReplyBank exposes TTS only. No ASR, chat, tool permission or microphone.
type ReplyBank struct {
	target   config.Target
	dir      string
	cheerful bool
	ctx      context.Context
	cancel   context.CancelFunc
}

func OpenReplies(raw string, key []byte, dir string, cheerful bool) (*ReplyBank, error) {
	defer clear(key)
	if !filepath.IsAbs(dir) || len(key) == 0 {
		return nil, invalid
	}
	cfg, err := config.Parse([]byte(raw))
	if err != nil || cfg.TTS.Provider != "deepseek" {
		return nil, invalid
	}
	plan, err := cfg.Resolve(config.Policy{Text: true, Audio: true, Secrets: map[string]string{cfg.DeepSeek.Key: string(key)}})
	if err != nil {
		return nil, invalid
	}
	ctx, cancel := context.WithCancel(context.Background())
	return &ReplyBank{plan.TTS, dir, cheerful, ctx, cancel}, nil
}
func (b *ReplyBank) Close() { b.cancel() }
func (b *ReplyBank) Cached(index int32) bool {
	phrase := ReplyText(index, b.cheerful)
	return phrase != "" && b.ctx.Err() == nil && readReply(replyPath(b.target, b.dir, phrase)) != nil
}
func (b *ReplyBank) Prepare(index int32) ([]byte, error) {
	return b.PrepareMetered(index, nil)
}
func (b *ReplyBank) PrepareMetered(index int32, s UsageSink) ([]byte, error) {
	var meter providers.Meter
	if s != nil {
		meter = s.OnUsage
	}
	phrase := ReplyText(index, b.cheerful)
	if phrase == "" || b.ctx.Err() != nil {
		return nil, invalid
	}
	ctx, cancel := context.WithTimeout(b.ctx, 8*time.Second)
	defer cancel()
	pcm := synthesizeReply(ctx, b.target, b.dir, phrase, func() bool { return ctx.Err() == nil }, meter)
	if ctx.Err() != nil || len(pcm) == 0 {
		return nil, invalid
	}
	if _, err := os.Stat(replyPath(b.target, b.dir, phrase)); err != nil {
		return nil, err
	}
	return pcm, nil
}
