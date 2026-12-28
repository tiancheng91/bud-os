// Package learning selects local activities without a chat session or network.
package learning

import "math/rand/v2"

type Skill struct {
	ID          string `json:"id"`
	Name        string `json:"name"`
	Recommended bool   `json:"recommended"`
}

type Topic struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

type Catalog struct {
	Skills []Skill `json:"skills"`
	Topics []Topic `json:"topics"`
}

func ForAge(months int) Catalog {
	c := Catalog{Skills: []Skill{
		{"sounds", "声音模仿", true}, {"babble", "咿呀学语", months < 24}, {"vocabulary", "认识世界", true},
		{"speak", "学说话", months >= 12}, {"english", "英语启蒙", false}, {"nursery", "早教儿歌", true}, {"storybook", "启蒙故事", true},
	}}
	for _, v := range cards {
		c.Topics = append(c.Topics, Topic{v.id, v.word})
	}
	return c
}

type Request struct {
	Months   int      `json:"months"`
	Enabled  []string `json:"enabled"`
	Topic    string   `json:"topic"`
	Previous string   `json:"previous"`
	Seed     int64    `json:"seed"`
	// Topic -> last day presented. No transcripts, song titles, or child identifiers.
	LastDay map[string]int64 `json:"-"`
	Today   int64            `json:"today"`
}

type Activity struct {
	Skill   string `json:"skill"`
	Topic   string `json:"topic"`
	Text    string `json:"text"`
	PauseMS int    `json:"pauseMs"`
}

func pick(r Request) *card {
	var recent, review, fresh []*card
	for i := range cards {
		c := &cards[i]
		if r.Topic != "" {
			if c.id == r.Topic {
				return c
			}
			continue
		}
		if c.id == r.Previous {
			continue
		}
		day, ok := r.LastDay[c.id]
		switch {
		case !ok || day > r.Today || day < r.Today-29:
			fresh = append(fresh, c)
		case day >= r.Today-2:
			recent = append(recent, c)
		default:
			review = append(review, c)
		}
	}
	if r.Topic != "" {
		return nil
	}
	rng := rand.New(rand.NewPCG(uint64(r.Seed), 1))
	roll := rng.IntN(10)
	// Approximate 50/30/20. Unavailable buckets give new topics priority.
	pool := fresh
	if roll < 5 && len(recent) > 0 {
		pool = recent
	} else if roll >= 5 && roll < 8 && len(review) > 0 {
		pool = review
	}
	if len(pool) == 0 {
		pool = review
	}
	if len(pool) == 0 {
		pool = recent
	}
	if len(pool) == 0 {
		return nil
	}
	return pool[rng.IntN(len(pool))]
}

func Plan(r Request) []Activity {
	result := make([]Activity, 0, 7)
	c := pick(r)
	if c == nil {
		return result
	}
	on := map[string]bool{}
	for _, id := range r.Enabled {
		on[id] = true
	}
	add := func(skill, a, b string, pause int) {
		if !on[skill] {
			return
		}
		if r.Seed&1 != 0 {
			a = b
		}
		result = append(result, Activity{skill, c.id, a, pause})
	}
	add("nursery", "", "", 0)
	echo := c.sound + "，" + c.sound + "。"
	add("sounds", c.scene+"。"+echo, echo+c.scene+"。", 4000)
	pair := c.syllable + c.syllable
	add("babble", c.syllable+"。"+pair+"。", pair+"。"+c.word+"。", 4000)
	word := c.word + "。"
	add("vocabulary", word+c.feature+"。", c.feature+"。"+word, 4000)
	phrase, sentence := c.phrase+"。", c.sentence+"。"
	switch {
	case r.Months < 18 && c.nickname == c.word:
		add("speak", word+phrase, phrase+word, 4000)
	case r.Months < 12:
		add("speak", c.nickname+"。"+word, word+c.nickname+"，"+c.nickname+"。", 4000)
	case r.Months < 18:
		add("speak", c.nickname+"。"+word+phrase, word+phrase, 4000)
	case r.Months < 24:
		add("speak", word+phrase, phrase+sentence, 4000)
	case r.Months < 36:
		add("speak", phrase+sentence, sentence+phrase, 4000)
	default:
		add("speak", word+c.expression+"。", sentence+c.expression+"。", 4000)
	}
	add("english", c.english+"。"+word+c.english+"。", word+c.english+"。", 4000)
	story := c.opening
	if r.Months >= 12 {
		story += c.middle
	}
	add("storybook", story+c.ending, c.secondStory, 2600)
	return result
}
