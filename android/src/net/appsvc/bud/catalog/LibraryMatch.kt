package net.appsvc.bud.catalog

import java.text.Normalizer

data class MusicFilter(
    val title: String = "",
    val album: String = "",
    val artist: String = "",
    val genre: String = "",
    val category: String = "", val favorite:Boolean=false,
    val language:String="", val contentType:String="", val vocal:String="", val tempo:String="", val scene:String=""
)

// Human-facing metadata only. A URI is never a searchable field.
private fun key(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
    .lowercase().filterNot { it.isWhitespace() || it == '《' || it == '》' }

private fun unsafeTerm(value: String): Boolean {
    if (value.isEmpty()) return false
    return value.length > 128 || value == "." || ".." in value || "%2f" in value ||
        "%5c" in value || "%2e" in value || value.any { it.isISOControl() || it in "/\\:" }
}

// Explicit equivalents only. Do not guess moods or genres from a song title.
private fun genreKey(value: String) = when (val name = key(value)) {
    "轻音", "輕音", "輕音樂", "easylistening", "lightmusic" -> "轻音乐"
    "摇篮曲", "催眠曲", "lullaby", "lullabies" -> "摇篮曲"
    "童谣", "儿童歌曲", "儿童音乐", "nurseryrhymes", "children'smusic" -> "儿歌"
    "古典乐", "古典音乐", "classical" -> "古典"
    "流行乐", "流行音乐", "pop" -> "流行"
    "爵士乐", "jazz" -> "爵士"
    "摇滚乐", "rock" -> "摇滚"
    "纯音乐", "instrumental" -> "纯音乐"
    "民谣", "folk" -> "民谣"
    else -> name
}

private fun rank(value: String, term: String): Int {
    if (term.isEmpty()) return 0
    val name = key(value)
    return when {
        name == term -> 2
        term in name -> 1
        else -> -1
    }
}

/**
 * All filters must match. Genre and category are closed matches. Prefer an
 * exact title, then exact album, then exact artist. Keep ties in library
 * order: a single-song caller must disambiguate ties before playing.
 */
fun matchLibrary(songs: List<Song>, query: MusicFilter): List<Song> {
    val category = when (key(query.category)) {
        "" -> null
        "kids", "儿歌", "童谣" -> 0
        "music", "音乐" -> 1
        "story", "故事" -> 2
        else -> return emptyList()
    }
    val title = key(query.title)
    val album = key(query.album)
    val artist = key(query.artist)
    val genre = genreKey(query.genre)
    val terms = listOf(title, album, artist, genre,query.language,query.contentType,query.vocal,query.tempo,query.scene)
    if (terms.any(::unsafeTerm) || (category == null && !query.favorite && terms.all { it.isEmpty() })) return emptyList()

    var best = -1
    val matches = ArrayList<Song>()
    for (song in songs) {
        if (category != null && song.category != category) continue
        if(query.favorite && !song.favorite)continue
        if(query.language!="" && query.language!=song.language)continue
        if(query.contentType!="" && query.contentType!=song.contentType)continue
        if(query.vocal!="" && query.vocal!=song.vocal)continue
        if(query.tempo!="" && query.tempo!=song.tempo)continue
        if(query.scene!="" && query.scene!=song.scene)continue
        if (genre.isNotEmpty() && genreKey(song.genre) != genre) continue
        val t = rank(song.title, title)
        if (t < 0) continue
        val nativeAlbum=rank(song.album, album)
        val a = if(album.isEmpty())0 else if(nativeAlbum==2)3 else maxOf(nativeAlbum,song.groupName.split('/').maxOfOrNull{rank(it,album)} ?: -1)
        if (a < 0) continue
        val r = rank(song.artist, artist)
        if (r < 0) continue
        val score = 12 * t + 3 * a + r
        if (score < best) continue
        if (score > best) {
            matches.clear()
            best = score
        }
        matches.add(song)
    }
    return matches
}

fun searchText(songs:List<Song>, query:String):List<Song> {
    val terms=query.trim().split(Regex("\\s+")).map(::key)
    if(terms.any{it.isEmpty() || unsafeTerm(it)})return emptyList()
    return songs.filter { song->
        val labels=listOf(song.title,song.artist,song.album,song.genre,song.groupName,
            song.language,song.tempo,song.vocal,song.scene,song.contentType,
            listOf("儿歌","音乐","故事")[song.category],if(song.favorite)"喜欢 收藏" else "").map(::key)
        terms.all{term->labels.any{it.contains(term)}}
    }
}
