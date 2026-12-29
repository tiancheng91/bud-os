//go:build !android && !bud_compact

package config

import (
	"bytes"
	"io"

	"gopkg.in/yaml.v3"
)

func decode(raw []byte, dst any) error {
	if len(raw) > Limit {
		return invalid
	}
	d := yaml.NewDecoder(bytes.NewReader(raw))
	d.KnownFields(true)
	if d.Decode(dst) != nil || d.Decode(new(any)) != io.EOF {
		return invalid
	}
	return nil
}
