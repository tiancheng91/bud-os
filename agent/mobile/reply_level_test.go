package mobile

import (
	"bytes"
	"encoding/binary"
	"testing"
)

func TestReplyLevel(t *testing.T) {
	const frame = 480
	silence := make([]byte, frame*30)
	if !bytes.Equal(levelReply(silence), silence) {
		t.Fatal("silence")
	}
	pcm := make([]byte, frame*105)
	for j := 20 * frame; j < 80*frame; j += 2 {
		v := 3000
		if j < 30*frame {
			v = 900
		}
		binary.LittleEndian.PutUint16(pcm[j:], uint16(v))
	}
	got := levelReply(pcm)
	if len(got) != 85*frame || binary.LittleEndian.Uint16(got[10*frame:]) <= 900 {
		t.Fatal("wrong onset or padding", len(got))
	}
	pcm = make([]byte, frame*30)
	binary.LittleEndian.PutUint16(pcm, 32768)
	levelReply(pcm)
	if sample := int16(binary.LittleEndian.Uint16(pcm)); sample >= 0 || sample < -28500 {
		t.Fatal("clipped", sample)
	}
}
