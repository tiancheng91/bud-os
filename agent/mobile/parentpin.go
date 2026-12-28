package mobile

import (
	"crypto/pbkdf2"
	"crypto/sha1"
)

// ParentPinDigest preserves the Android numeric PIN format. Only D10 calls
// this binding. Keep all work on the existing serial verification worker.
func ParentPinDigest(digits, salt []byte) ([]byte, error) {
	return pbkdf2.Key(sha1.New, string(digits), salt, 30000, 32)
}
