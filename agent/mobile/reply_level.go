package mobile

import (
	"encoding/binary"
	"math"
)

// levelReply adjusts a private 24 kHz PCM16 buffer. Keep up to 100 ms
// before speech for speaker startup, and never stretch or pitch-shift it.
func levelReply(pcm []byte) []byte {
	const frame = 240
	if len(pcm) < 2*frame || len(pcm)%2 != 0 || len(pcm) > maxWakeBytes {
		return pcm
	}
	n := len(pcm) / 2
	sample := func(i int) float64 { return float64(int16(binary.LittleEndian.Uint16(pcm[i*2:]))) }
	var levels [maxWakeBytes / (2 * frame)]float64
	var peak float64
	count := (n + frame - 1) / frame
	for i := 0; i < count; i++ {
		end := min(n, (i+1)*frame)
		var energy float64
		for j := i * frame; j < end; j++ {
			x := sample(j)
			energy += x * x
		}
		levels[i] = math.Sqrt(energy / float64(end-i*frame))
		peak = max(peak, levels[i])
	}
	if peak < 128 {
		return pcm
	}
	first, last, voiced := count, 0, 0
	var sum float64
	for i, v := range levels[:count] {
		if v >= peak*.055 {
			first, last = min(first, i), i
			sum += v * v
			voiced++
		}
	}
	var onset float64
	for _, v := range levels[first:min(count, first+10)] {
		onset = max(onset, v)
	}
	boost := min(1.65, max(1.0, .89*peak/onset))
	start, end := max(0, first-10)*frame, min(n, (last+16)*frame)
	gain := min(1.8, max(.75, 3000/math.Sqrt(sum/float64(voiced))))
	weight := func(i int) float64 {
		return 1 + (boost-1)*min(1.0, max(0.0, float64((first+22)*frame-i)/(12*frame)))
	}
	var highest float64
	for i := start; i < end; i++ {
		highest = max(highest, math.Abs(sample(i))*weight(i))
	}
	gain = min(gain, 28500/highest)
	for i := start; i < end; i++ {
		v := int16(sample(i) * weight(i) * gain)
		binary.LittleEndian.PutUint16(pcm[2*i:], uint16(v))
	}
	return pcm[2*start : 2*end]
}
