// Command course-text enumerates the same local activities as the app.
package main

import (
	"bud/learning"
	"fmt"
)

func main() {
	for month := 0; month <= 84; month++ {
		catalog := learning.ForAge(month)
		var enabled []string
		for _, s := range catalog.Skills {
			enabled = append(enabled, s.ID)
		}
		for _, topic := range catalog.Topics {
			for seed := range 2 {
				for _, a := range learning.Plan(learning.Request{
					Months: month, Topic: topic.ID, Enabled: enabled, Seed: int64(seed),
				}) {
					if a.Skill != "nursery" {
						fmt.Printf("regular/%s/%s\t%s\n", a.Topic, a.Skill, a.Text)
					}
				}
			}
		}
	}
}
