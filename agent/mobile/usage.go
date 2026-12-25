package mobile

// UsageSink is independent of turn callbacks. A cancelled turn can still have
// metered audio and background summaries can finish after the UI has moved on.
// asr_ms reports one completed DeepSeek audio duration per request before rounding.
type UsageSink interface {
	OnUsage(kind string, units, cached, output int64)
}

func (e *Engine) SetUsageSink(s UsageSink) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.closed || e.last != 0 || e.current != nil || s == nil {
		return invalid
	}
	e.meter = s.OnUsage
	return nil
}
