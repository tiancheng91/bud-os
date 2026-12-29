//go:build android || bud_compact

package config

import "encoding/json/v2"

// Only the prevalidated JSON profile is shipped on Android. Reject duplicate
// fields, unknown settings and trailing data before applying policy checks.
func decode(raw []byte, dst any) error {
	if len(raw) > Limit || json.Unmarshal(raw, dst, json.RejectUnknownMembers(true)) != nil {
		return invalid
	}
	return nil
}
