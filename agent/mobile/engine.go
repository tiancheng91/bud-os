// Package mobile exposes only the scalar, byte-slice and callback API bound to Kotlin.
package mobile

import (
	"bud/config"
	"bud/dialog"
	"bud/mcp"
	"bud/providers"
	"bud/skills"
	"bud/tools"
	"bytes"
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"sync"
	"time"
)

const maxInputBytes = 2048

type Callback interface {
	OnEvent(event string)
	OnPCM(turnID int64, pcm []byte)
}
type Engine struct {
	meter              providers.Meter
	gate               PlaybackGate
	cheerful, varied   bool
	lastWake, lastPlay int32
	profile            skills.Profile
	stage              string // Set once at construction. Never infer age from speech.
	mu                 sync.Mutex
	cb                 Callback
	session            string
	next               config.Plan
	current            *turn
	last               int64
	window             dialog.Window
	contextMode        string
	closed             bool
	timeout            time.Duration
}
type input struct {
	data   []byte
	text   string
	finish bool
}
type turn struct {
	*Engine
	id       int64
	plan     config.Plan
	ctx      context.Context
	cancel   context.CancelFunc
	inputs   chan input
	events   chan providers.ASREvent
	ack      chan string
	pending  string
	sealed   bool
	size     int
	seq      int64
	cacheDir string
	canPause bool
	fromWake bool
}

var stale = errors.New("inactive or already submitted")
var invalid = errors.New("invalid input")

func newEngine(cb Callback) *Engine {
	var nonce [12]byte
	rand.Read(nonce[:])
	return &Engine{cb: cb, session: hex.EncodeToString(nonce[:]), timeout: 90 * time.Second}
}

func Init(raw string, cb Callback) (*Engine, error) {
	if cb == nil {
		return nil, invalid
	}
	e := newEngine(cb)
	if err := e.Configure(raw, "", "{}", false, false, false); err != nil {
		return nil, err
	}
	return e, nil
}

// Configure accepts credential references in the profile. Values are transient, supplied
// separately by the local caller. Update becomes visible at the next StartTurn.
func (e *Engine) Configure(raw, bindings, credentialsJSON string, audio, text, private bool) error {
	c, err := config.Parse([]byte(raw))
	if err != nil {
		return err
	}
	p := config.Policy{Audio: audio, Text: text, Private: private}
	if bindings != "" {
		p.Bindings, err = config.Bindings([]byte(bindings))
		if err != nil {
			return err
		}
	}
	if json.Unmarshal([]byte(credentialsJSON), &p.Secrets) != nil {
		return invalid
	}
	plan, err := c.Resolve(p)
	if err != nil {
		return err
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.closed || plan.Revision <= e.next.Revision {
		return stale
	}
	e.next = plan
	e.window.Reset()
	return nil
}
// SetContextMode is immutable after the first turn, like the skill profile.
// The Android client explicitly selects auto by default. Other clients keep
// the existing long mode unless configured before their first turn.
func (e *Engine) SetContextMode(mode string) error {
	if mode != "off" && mode != "short" && mode != "auto" && mode != "long" {
		return invalid
	}
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.last != 0 || e.closed || e.current != nil {
		return stale
	}
	e.contextMode = mode
	return nil
}

func (e *Engine) StartTurn(id int64) error {
	return e.startTurn(id, "", false, false)
}
func (e *Engine) startTurn(id int64, dir string, canPause, fromWake bool) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.closed || id <= e.last {
		return stale
	}
	e.stop()
	ctx, cancel := context.WithTimeout(context.Background(), e.timeout)
	t := &turn{Engine: e, id: id, ctx: ctx, cancel: cancel, plan: e.next, inputs: make(chan input, 24), events: make(chan providers.ASREvent, 32), ack: make(chan string, 1)}
	t.cacheDir = dir
	t.canPause = canPause
	t.fromWake = fromWake
	e.last = id
	e.current = t
	go t.run()
	return nil
}
func (e *Engine) stop() {
	if t := e.current; t != nil {
		e.current = nil
		t.cancel()
	}
}
func (e *Engine) Cancel(id int64) {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.current != nil && e.current.id == id {
		e.stop()
	}
}
func (e *Engine) Close() {
	e.mu.Lock()
	defer e.mu.Unlock()
	e.closed = true
	e.stop()
	e.window.Reset()
	e.next = config.Plan{}
}
func (e *Engine) SubmitWav(id int64, wav []byte) error {
	if !providers.WAV(wav) {
		return invalid
	}
	return e.feed(id, input{data: wav, finish: true}, false)
}
func (e *Engine) SubmitText(id int64, s string) error {
	if len(s) > maxInputBytes || s == "" {
		return invalid
	}
	return e.feed(id, input{text: s, finish: true}, false)
}
func (e *Engine) PushPCM(id int64, b []byte) error {
	if len(b) == 0 || len(b)%640 != 0 || len(b) > 640*10 {
		e.Cancel(id)
		return invalid
	}
	return e.feed(id, input{data: b}, true)
}
func (e *Engine) FinishInput(id int64) error { return e.feed(id, input{finish: true}, true) }
func (e *Engine) feed(id int64, in input, stream bool) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	t := e.current
	if t == nil || t.id != id || t.ctx.Err() != nil || t.sealed || stream != (t.plan.ASR.Protocol == "funasr-websocket") {
		return stale
	}
	t.size += len(in.data)
	if stream && (t.size > providers.MaxPCM || t.size == 0) {
		e.stop()
		return invalid
	}
	t.sealed = in.finish
	in.data = bytes.Clone(in.data)
	select {
	case t.inputs <- in:
		return nil
	default:
		e.stop()
		return errors.New("audio queue full")
	}
}
func (e *Engine) SubmitToolResult(id int64, command, receipt string) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	t := e.current
	if t == nil || t.id != id || t.ctx.Err() != nil || command == "" || t.pending != command || len(receipt) > tools.MaxReceiptBytes || receipt == "" {
		return stale
	}
	t.pending = ""
	t.ack <- receipt
	return nil
}
func (t *turn) active() bool {
	t.mu.Lock()
	defer t.mu.Unlock()
	return t.current == t && t.ctx.Err() == nil
}

// A single worker delivers callbacks in order. Kotlin rechecks the ID after
// crossing the main-thread queue, including when cancelled mid-callback.
func (t *turn) emit(kind string, payload any) {
	t.mu.Lock()
	current := t.current == t
	t.mu.Unlock()
	if !current || (t.ctx.Err() != nil && !((kind == "error" || kind == "wake_done") && t.ctx.Err() == context.DeadlineExceeded)) {
		return
	}
	t.seq++
	b, _ := json.Marshal(map[string]any{"session_id": t.session, "turn_id": t.id, "seq": t.seq, "type": kind, "payload": payload})
	t.cb.OnEvent(string(b))
}
func (t *turn) run() {
	defer t.Cancel(t.id)
	t.emit("listening", nil)
	text, err := t.listen()
	if err == nil && t.active() {
		err = t.answer(text)
	}
	if t.ctx.Err() == context.Canceled {
		return
	}
	if t.ctx.Err() == context.DeadlineExceeded {
		t.emit("error", "timeout")
	} else if err != nil {
		t.emit("error", "unavailable")
	} else {
		t.emit("done", nil)
	}
}
func (t *turn) listen() (string, error) {
	a := t.plan.ASR
	if a.Protocol != "funasr-websocket" {
		select {
		case <-t.ctx.Done():
			return "", stale
		case in := <-t.inputs:
			if in.text != "" {
				return in.text, nil
			}
			if a.Provider == "mock" {
				return "月亮为什么是弯的？", nil
			}
			var asr providers.ASR = providers.Speech{Target: a, Meter: t.meter}
			return asr.Transcribe(t.ctx, in.data)
		}
	}
	id := fmt.Sprintf("%s-%d", t.session, t.id)
	var asr providers.StreamingASR = providers.TwoPass{Target: a}
	s, err := asr.Open(t.ctx, id, func(ev providers.ASREvent) {
		select {
		case t.events <- ev:
		case <-t.ctx.Done():
		default:
			t.cancel()
		}
	})
	if err != nil {
		return "", err
	}
	defer s.Cancel()
	var last int64
	done := false
	for {
		select {
		case <-t.ctx.Done():
			return "", stale
		case in := <-t.inputs:
			if in.finish {
				done = true
				err = s.FinishInput()
			} else {
				err = s.PushPCM(in.data)
			}
			if err != nil {
				return "", err
			}
		case ev := <-t.events:
			if ev.TurnID != id || ev.Seq <= last {
				continue
			}
			last = ev.Seq
			switch ev.Kind {
			case "partial", "corrected":
				t.emit(ev.Kind, ev.Text)
			case "final":
				if done {
					return ev.Text, nil
				}
				return "", invalid
			default:
				return "", invalid
			}
		}
	}
}
func (t *turn) answer(text string) error {
	text = tools.Clean(text)
	if len(text) > maxInputBytes || !validUtterance(text, t.fromWake) {
		t.emit("empty", nil)
		return nil
	}
	if event := shortcut(text); event != "" && (event != "pause_now" || t.canPause) {
		t.emit(event, nil)
		return nil
	}
	switch strings.TrimRight(text, "。！! ") {
	case "回首页", "回到首页", "返回首页", "回主页", "回到主页", "返回主页":
		t.emit("home", nil)
		return nil
	}
	t.emit("final", text)
	t.meter.Count("turn", 1)
	// Only one physical action per turn, even if the model changes call IDs.
	fired, queried := false, false
	execute := func(id string, a tools.Action) (string, error) {
		if fired || !a.Valid() || !t.active() || (queried && a.Op == "search_library") {
			return "", stale
		}
		if a.Op == "search_library" {
			if a.Title == "" && a.Album == "" && a.Artist == "" {
				a = mediaFilter(text, a)
			}
			queried = true
		} else {
			fired = true
		}
		cmd := fmt.Sprintf("%s-%d-%s", t.session, t.id, a.Op)
		t.mu.Lock()
		t.pending = cmd
		t.mu.Unlock()
		t.emit("command", struct {
			CommandID string `json:"command_id"`
			tools.Action
		}{cmd, a})
		select {
		case r := <-t.ack:
			t.emit("receipt", r)
			return r, nil
		case <-time.After(3 * time.Second):
			t.mu.Lock()
			t.pending = ""
			t.mu.Unlock()
			return "", errors.New("tool timeout")
		case <-t.ctx.Done():
			return "", stale
		}
	}
	model := providers.Flash{Target: t.plan.Chat, Meter: t.meter, Stage: t.stage, Profile: t.profile}
	if line, matched, err := mcp.Utilities(t.ctx, t.profile, text, model.Choose, execute); matched {
		if err == nil && t.active() {
			t.utilityReply(line)
		}
		return err
	}
	action, blocked := tools.Rule(text)
	relative := action.Op == "play_match" && mcp.RelativeTrack(text)
	if t.plan.Chat.Provider != "mock" && (!action.Valid() || relative) && mcp.ControlCandidate(text) {
		op, err := mcp.Control(t.ctx, text, model.Choose)
		if err != nil || !t.active() {
			return err
		}
		switch op {
		case "stop", "pause", "sleep":
			if op != "pause" || t.canPause {
				t.emit(map[string]string{"stop": "stop_all", "pause": "pause_now", "sleep": "sleep_now"}[op], nil)
			} else {
				t.emit("empty", nil)
			}
			return nil
		case "previous", "next", "resume":
			if op == "previous" {
				op = "prev"
			}
			action, blocked = tools.Action{Op: op}, false
		default:
			// A declined playback request must not reach a second actuator.
			if blocked || relative || mcp.SelectMusic(text, action) {
				t.emit("empty", nil)
				return nil
			}
		}
	}
	if blocked {
		t.emit("text", "没有执行操作。")
		return nil
	}
	if mcp.SelectMusic(text, action) {
		selected, err := mcp.Pick(t.ctx, text, model.Choose)
		if err != nil {
			return err
		}
		if !selected.Valid() {
			t.utilityReply("这次没能播放呢。")
			return nil
		}
		action = selected
	}
	if action.Valid() && action.Op != "search_library" {
		receipt, err := execute("rule", action)
		if err == nil {
			t.replyToCommand(action.Op, receipt)
		}
		return err
	}
	// Only a conversational turn needs the window. A control action, including
	// starting a lesson, never reads history or waits on a summary.
	t.mu.Lock()
	if t.current != t || t.ctx.Err() != nil {
		t.mu.Unlock()
		return stale
	}
	var history []providers.Exchange
	if t.contextMode != "off" && t.plan.Revision == t.next.Revision {
		if t.contextMode == "auto" {
			t.window.ExpireIdle(time.Now())
		}
		model.Summary, history = t.window.Snapshot()
	}
	t.mu.Unlock()

	var answer, sentence strings.Builder
	var responder dialog.Agent = dialog.Local{Model: model, History: history, Execute: execute}
	// Do not make the model's HTTP stream wait for AudioTrack to play previous sentences.
	ctx, cancel := context.WithCancel(t.ctx)
	defer cancel()
	lines := make(chan string, 12)
	spoken := make(chan error, 1)
	go func() {
		voice := providers.Speech{Target: t.plan.TTS, Meter: t.meter}
		firstSpoken := true
		for line := range lines {
			if t.plan.TTS.Provider == "mock" {
				continue
			}
			if ctx.Err() != nil {
				spoken <- ctx.Err()
				return
			}
			if !t.readyToSpeak(firstSpoken) || ctx.Err() != nil {
				cancel()
				spoken <- stale
				return
			}
			firstSpoken = false
			err := voice.Synthesize(ctx, line, t.plan.TTS.Voice, func(b []byte) error {
				if !t.active() {
					return stale
				}
				t.cb.OnPCM(t.id, b)
				return nil
			})
			if err != nil {
				cancel()
				spoken <- err
				return
			}
		}
		spoken <- nil
	}()
	first := true
	pending := 0
	flush := func() error {
		line := strings.TrimSpace(sentence.String())
		sentence.Reset()
		pending = 0
		if line == "" {
			return nil
		}
		first = false
		select {
		case lines <- line:
			return nil
		case <-ctx.Done():
			return ctx.Err()
		}
	}
	err := responder.Stream(ctx, dialog.Request{SessionID: t.session, TurnID: t.id, Text: text}, func(delta string) error {
		if !t.active() {
			return stale
		}
		if answer.Len()+len(delta) > 4096 {
			return invalid
		}
		t.emit("text", delta)
		answer.WriteString(delta)
		for _, r := range delta {
			sentence.WriteRune(r)
			pending++
			if speechBreak(r, first, pending) {
				if err := flush(); err != nil {
					return err
				}
			}
		}
		return nil
	})
	if err == nil {
		err = flush()
	}
	if err != nil {
		cancel()
	}
	close(lines)
	speechErr := <-spoken
	if err != nil {
		return err
	}
	if speechErr != nil {
		return speechErr
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	if t.current == t && t.ctx.Err() == nil && t.plan.Revision == t.next.Revision {
		pair := providers.Exchange{Question: text, Answer: answer.String()}
		switch t.contextMode {
		case "off":
			return nil
		case "auto":
			pair.Question = model.UserMessage(text)
			t.window.AddAuto(pair, time.Now())
		case "short":
			t.window.AddRecent(pair)
		default:
			var summarize dialog.Summarize
			if t.plan.BackgroundSummary {
				summarize = model.Summarize
			}
			t.window.Add(pair, summarize)
		}
	}
	return nil
}
