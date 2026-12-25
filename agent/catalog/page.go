package catalog

import (
	"bud/tagging"
	"regexp"
	"strings"
)

type Song struct {
	URI            string `json:"uri"`
	Title          string `json:"title"`
	Category       int    `json:"cat"`
	Track          int    `json:"track,omitempty"`
	Group          string `json:"group,omitempty"`
	AlbumSource    string `json:"album_src,omitempty"`
	ArtistSource   string `json:"artist_src,omitempty"`
	GenreSource    string `json:"genre_src,omitempty"`
	NeedsTagging   bool   `json:"pending,omitempty"`
	Favorite       bool   `json:"favorite,omitempty"`
	CustomQuestion bool   `json:"custom,omitempty"`
	Tags
}

func (s *Store) Songs(after string) ([]Song, error) { return s.page(after, false) }

// Resolve manual > embedded/inferred > current suggestions in one indexed join.
// Explicit names keep this independent of the order in older Android schemas.
func (s *Store) page(after string, pending bool) ([]Song, error) {
	const selectPage = `SELECT m.uri,m.title,m.cat,m.track,m.group_name,
 m.album_src,m.artist_src,m.genre_src,m.album,m.artist,m.genre,m.language,m.content_type,m.vocal,m.tempo,m.scene,
 m.ai_version,m.ai_album,m.ai_artist,m.ai_genre,m.ai_language,m.ai_content_type,m.ai_vocal,m.ai_tempo,m.ai_scene,m.ai_question,
 f.identity IS NOT NULL,ifnull(e.album,''),ifnull(e.artist,''),ifnull(e.genre,''),ifnull(e.language,''),
 ifnull(e.content_type,''),ifnull(e.vocal,''),ifnull(e.tempo,''),ifnull(e.scene,''),ifnull(e.question,'')
 FROM media m LEFT JOIN manual_tags e ON m.identity=e.identity
 LEFT JOIN favorites f ON m.identity=f.identity WHERE m.uri>? AND (? OR m.ai_version<>?)
 ORDER BY m.uri LIMIT ?`
	limit := PageSize
	if pending {
		limit = tagging.MaxBatch
	}
	rows, err := s.db.Query(selectPage, after, !pending, s.version, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	result := make([]Song, 0, limit)
	for rows.Next() {
		var song Song
		var auto, manual Tags
		var version string
		if err = rows.Scan(&song.URI, &song.Title, &song.Category, &song.Track, &song.Group,
			&song.AlbumSource, &song.ArtistSource, &song.GenreSource,
			&song.Album, &song.Artist, &song.Genre, &song.Language, &song.ContentType, &song.Vocal, &song.Tempo, &song.Scene,
			&version, &auto.Album, &auto.Artist, &auto.Genre, &auto.Language, &auto.ContentType, &auto.Vocal, &auto.Tempo, &auto.Scene, &auto.Question,
			&song.Favorite, &manual.Album, &manual.Artist, &manual.Genre, &manual.Language, &manual.ContentType, &manual.Vocal, &manual.Tempo, &manual.Scene, &manual.Question); err != nil {
			return nil, err
		}
		song.NeedsTagging = version != s.version
		song.CustomQuestion = manual.Question != ""
		if song.NeedsTagging {
			auto = Tags{}
		}
		override := func(field *string, user, suggested string, source *string) {
			if user != "" {
				*field = user
				if source != nil {
					*source = "manual"
				}
			} else if *field == "" && suggested != "" {
				*field = suggested
				if source != nil {
					*source = "ai"
				}
			}
		}
		override(&song.Album, manual.Album, auto.Album, &song.AlbumSource)
		override(&song.Artist, manual.Artist, auto.Artist, &song.ArtistSource)
		override(&song.Genre, manual.Genre, auto.Genre, &song.GenreSource)
		override(&song.Language, manual.Language, auto.Language, nil)
		override(&song.ContentType, manual.ContentType, auto.ContentType, nil)
		override(&song.Vocal, manual.Vocal, auto.Vocal, nil)
		override(&song.Tempo, manual.Tempo, auto.Tempo, nil)
		override(&song.Scene, manual.Scene, auto.Scene, nil)
		override(&song.Question, manual.Question, auto.Question, nil)
		if song.Vocal == "纯音乐" {
			song.Language = ""
		}
		result = append(result, song)
	}
	return result, rows.Err()
}

const suggestionSQL = `UPDATE media SET ai_album=?,ai_artist=?,ai_genre=?,ai_language=?,
 ai_content_type=?,ai_vocal=?,ai_tempo=?,ai_scene=?,ai_question=?,ai_version=?
 WHERE uri=? AND ai_version<>?`

func (s *Store) Suggest(uri string, t Tags) error {
	t = t.cleaned()
	_, err := s.db.Exec(suggestionSQL, t.Album, t.Artist, t.Genre, t.Language, t.ContentType, t.Vocal, t.Tempo, t.Scene, t.Question, s.version, uri, s.version)
	return err
}

var unsafeLabel = regexp.MustCompile(`(?i)%2f|[\p{Cc}:/\\]`)

func display(v string) string { return strings.TrimSpace(clean(unsafeLabel.ReplaceAllString(v, " "))) }

// TagNext performs exactly one local batch. No grant, filename, URL or directory
// path is passed to a model. A cache entry is still written for an empty reply.
func (s *Store) TagNext(after string) (string, error) {
	page, err := s.page(after, true)
	if err != nil || len(page) == 0 {
		return "", err
	}
	var labels []tagging.Metadata
	var uris []string
	for _, item := range page {
		if item.Category != 2 && item.Genre != "" && item.Artist != "" && item.Album != "" && item.Scene != "" &&
			item.Language != "" && item.Vocal != "" && item.Tempo != "" && item.ContentType != "" {
			continue
		}
		labels = append(labels, tagging.Metadata{Story: item.Category == 2, Title: display(item.Title), Album: display(item.Album),
			Artist: display(item.Artist), Genre: display(item.Genre), Group: display(item.Group[strings.LastIndexByte(item.Group, '/')+1:])})
		uris = append(uris, item.URI)
	}
	next := page[len(page)-1].URI
	if len(labels) == 0 {
		return next, nil
	}
	replies, err := tagging.Mock(labels)
	if err != nil {
		return "", err
	}
	tags := make([]tagging.Suggestion, len(labels))
	for _, patch := range replies {
		if patch.Index >= 0 && patch.Index < len(tags) && patch.Confidence >= tagging.MinConfidence {
			tags[patch.Index] = patch
		}
	}
	tx, err := s.db.Begin()
	if err != nil {
		return "", err
	}
	defer tx.Rollback()
	stmt, err := tx.Prepare(suggestionSQL)
	if err != nil {
		return "", err
	}
	defer stmt.Close()
	for index, uri := range uris {
		t := tags[index]
		if _, err = stmt.Exec(t.Album, t.Artist, t.Genre, t.Language, t.ContentType, t.Vocal, t.Tempo, t.Scene, t.Question, s.version, uri, s.version); err != nil {
			return "", err
		}
	}
	return next, tx.Commit()
}
