package mobile

import (
	"encoding/hex"
	"testing"
)

func TestParentPinCompatibility(t *testing.T) {
	// Synthetic ASCII vectors from Python hashlib, including a leading zero.
	salt := []byte("0123456789abcdef")
	for pin, want := range map[string]string{
		"0123": "2076735d1e34d87cbd3f38702b5d7145882fdb52b982bcff73bd60b4f8b48269",
		"12345678": "093f9ec018828be0688ac85240997a1c8a85c3316536f58916210ecadc6ae96d",
	} {
		got, err := ParentPinDigest([]byte(pin), salt)
		if err != nil || hex.EncodeToString(got) != want {
			t.Fatal("parent PIN encoding changed")
		}
	}
}
