package mobile

import (
	"bud/mcp/reminder"
	"bud/tools"
	"encoding/json"
	"time"
)

// PlanReminder is independent from chat lifecycle and provider authorization.
// Android's Go time.Local is UTC, so take the device zone explicitly.
func PlanReminder(request, tasks, zone string, offsetSeconds, nowMillis int64) (string, error) {
	// Budget for JSON escaping, UUID and timestamps separately from spoken input.
	const maxEntryBytes = 6*maxInputBytes + 512
	if len(request) > maxEntryBytes || len(tasks) > 5*maxEntryBytes+8 || len(zone) > 64 || offsetSeconds < -50400 || offsetSeconds > 50400 {
		return "", invalid
	}
	var a tools.Action
	var items []reminder.Task
	if json.Unmarshal([]byte(request), &a) != nil || json.Unmarshal([]byte(tasks), &items) != nil || len(items) > 5 || len(a.Note) > maxInputBytes {
		return "", invalid
	}
	loc, err := time.LoadLocation(zone)
	if err != nil || zone == "" || zone == "Local" {
		loc = time.FixedZone("device", int(offsetSeconds))
	}
	now := time.UnixMilli(nowMillis).In(loc)
	plan := reminder.Decide(a, items, now)
	result, err := json.Marshal(plan)
	return string(result), err
}
