package mobile

import (
	"bud/learning"
	"bud/providers"
	"context"
	"encoding/json"
	"time"
)

func LessonCatalog(months int32) string {
	data, _ := json.Marshal(learning.ForAge(int(months)))
	return string(data)
}

type lessonInput struct {
	learning.Request
	Minutes int `json:"minutes"`
}

func schedule(ctx context.Context, path, request string, planner learning.Planner) (string, error) {
	var r lessonInput
	if len(request) > 4096 || json.Unmarshal([]byte(request), &r) != nil || r.Months < 0 || len(r.Enabled) > 7 ||
		(r.Minutes != 5 && r.Minutes != 10 && r.Minutes != 15) {
		return "", invalid
	}
	if path != "" && r.Topic == "" {
		if j, err := learning.OpenJournal(path); err == nil {
			r.LastDay, _ = j.LastDay(r.Today)
			j.Close()
		}
	}
	data, err := json.Marshal(learning.Build(ctx, r.Request, r.Minutes, planner))
	return string(data), err
}

// PlanLessons needs neither a voice engine nor credentials.
func PlanLessons(path, request string) (string, error) {
	return schedule(context.Background(), path, request, nil)
}

// StartLessonPlan makes at most one isolated request. A local plan is always
// ready if the caller is still active but the provider timed out or failed.
func (e *Engine) StartLessonPlan(id int64, path, request string) error {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.closed || id <= e.last || e.next.Chat.Provider != "deepseek" {
		return invalid
	}
	e.stop()
	ctx, cancel := context.WithCancel(context.Background())
	t := &turn{Engine: e, id: id, ctx: ctx, cancel: cancel, plan: e.next, sealed: true}
	e.last, e.current = id, t
	go func() {
		defer t.Cancel(id)
		limited, stop := context.WithTimeout(ctx, 4*time.Second)
		defer stop()
		plan, err := schedule(limited, path, request, providers.Flash{Target: t.plan.Chat, Meter: t.meter})
		if !t.active() {
			return
		}
		if err != nil {
			t.emit("error", "plan")
			return
		}
		t.emit("lesson_plan", plan)
	}()
	return nil
}

func RecordLesson(path, entry string) error {
	var e learning.Entry
	if len(entry) > 2048 || json.Unmarshal([]byte(entry), &e) != nil {
		return invalid
	}
	j, err := learning.OpenJournal(path)
	if err != nil {
		return err
	}
	defer j.Close()
	return j.Record(e)
}

func RecentLessons(path string, day int64) (string, error) {
	j, err := learning.OpenJournal(path)
	if err != nil {
		return "", err
	}
	defer j.Close()
	entries, err := j.Recent(day)
	if err != nil {
		return "", err
	}
	data, err := json.Marshal(entries)
	return string(data), err
}

func ClearLessons(path string) error {
	j, err := learning.OpenJournal(path)
	if err != nil {
		return err
	}
	defer j.Close()
	_, err = j.Exec("DELETE FROM journal")
	return err
}
