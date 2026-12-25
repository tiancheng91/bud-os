package net.appsvc.bud.catalog

/** Only the first level can be a category. Preserve remaining directories as a user group. */
internal data class CatalogFolder(val category: Int? = null, val groupName: String = "") {
    fun child(name: String): CatalogFolder? {
        val label = name.trim()
        if (label.isEmpty() || label.startsWith('.')) return null
        if (category == null) {
            when (label) {
                "儿歌" -> return CatalogFolder(0)
                "音乐" -> return CatalogFolder(1)
                "故事" -> return CatalogFolder(2)
            }
        }
        return CatalogFolder(category ?: 1, if (groupName.isEmpty()) label else "$groupName/$label")
    }
}

internal data class CatalogTags(
    val title: String = "", val album: String = "", val artist: String = "",
    val genre: String = "", val track: String = "",
    val language: String = "", val contentType: String = "", val vocal: String = "",
    val tempo: String = "", val scene: String = "", val question:String = ""
)

private val trackPrefix = Regex("""^([0-9]{1,4})[.、_\s-]+(.+)$""")
private val artistTitle = Regex("""^([^/\\:：\[\]【】]{1,48}?)\s+[-–—]\s+(.+)$""")
private val artistLabel = Regex("""^(?:歌手|艺人|演唱|artist)\s*[:：=]\s*(.{1,48})$""", RegexOption.IGNORE_CASE)
private val extensions = setOf("mp3", "wav", "m4a", "ogg", "flac", "aac", "opus", "amr")
private val genres = listOf("摇篮曲", "轻音乐", "钢琴", "古典", "纯音乐", "爵士", "民谣", "摇滚", "流行音乐", "童谣")
private val boundaries = Regex("""[ /_\-·()（）【】\[\]，、]+""")
private fun genreHint(value: String): String {
    for (part in boundaries.split(value)) {
        when (part.lowercase()) {
            "lullaby", "催眠曲" -> return "摇篮曲"
            "piano", "钢琴曲" -> return "钢琴"
            "classical", "古典音乐", "古典乐" -> return "古典"
            "instrumental" -> return "纯音乐"
            "lightmusic" -> return "轻音乐"
            in genres -> return part
        }
        if (part.endsWith("摇篮曲")) return "摇篮曲"
        if (part.endsWith("轻音乐")) return "轻音乐"
        if (part.endsWith("钢琴版") || part.endsWith("钢琴曲")) return "钢琴"
    }
    return ""
}

internal fun isAudio(name: String, mime: String) = !name.startsWith('.') &&
    (mime.startsWith("audio/") || name.substringAfterLast('.', "").lowercase() in extensions)

// Do not guess language from the script used in a filename or tempo from an artist.
private fun contextTags(path: String, category: Int?, genre: String): CatalogTags {
    fun has(vararg words: String) = words.any { path.contains(it, ignoreCase = true) }
    val chinese = has("中文", "汉语", "普通话")
    val english = has("英文", "英语", "English")
    val language = when {
        has("中英", "双语", "bilingual") -> "双语"
        chinese && english -> ""
        english -> "英文"
        chinese -> "中文"
        has("法语", "德语", "日语", "西班牙语", "韩语") -> "其他"
        else -> ""
    }
    val content = when {
        has("自然声", "自然白噪音", "大自然的声音", "海浪声", "溪水声", "雨声录音") -> "自然声"
        has("童谣", "nursery rhymes") -> "童谣"
        category == 0 || has("儿歌", "儿童歌曲") -> "儿歌"
        category == 2 || has("故事", "storytime") -> "故事"
        category == 1 || genre.isNotEmpty() || has("音乐") -> "音乐"
        else -> ""
    }
    val vocal = when {
        has("纯音乐", "无人声", "无歌词", "instrumental", "纯伴奏") || genre == "纯音乐" -> "纯音乐"
        has("人声", "朗读", "朗诵", "清唱", "领唱") -> "人声"
        else -> ""
    }
    val tempo = when {
        has("欢快", "轻快", "快节奏") -> "欢快"
        has("舒缓", "慢节奏", "缓慢", "慢版") -> "舒缓"
        has("中速", "适中") -> "适中"
        else -> ""
    }
    val scene = when {
        has("睡前", "哄睡", "入眠", "bedtime") -> "睡前"
        has("安抚", "摇篮曲", "催眠曲") -> "安抚"
        has("磨耳朵", "语感启蒙") -> "磨耳朵"
        has("亲子游戏", "游戏歌", "律动", "游戏时间") -> "游戏"
        else -> ""
    }
    return CatalogTags(language = if(vocal=="纯音乐") "" else language, contentType = content,
        vocal = vocal, tempo = tempo, scene = scene)
}

internal fun CatalogFolder.song(uri: String, file: String, tags: CatalogTags): Song {
    val base = file.substringBeforeLast('.').trim()
    val match = trackPrefix.matchEntire(base)
    val index = tags.track.substringBefore('/').trim().toIntOrNull()?.takeIf { it > 0 }
        ?: match?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val stripped = match?.groupValues?.get(2)?.trim() ?: base
    val parts = artistTitle.matchEntire(stripped)?.groupValues
    val groups = groupName.split('/').asReversed()
    val artist = tags.artist.trim().ifEmpty {
        groups.firstNotNullOfOrNull { artistLabel.matchEntire(it)?.groupValues?.get(1) }
            ?: parts?.get(1)?.trim()?.takeIf { genreHint(it).isEmpty() && it.any(Char::isLetter) }.orEmpty()
    }
    val genre = tags.genre.trim().ifEmpty {
        genreHint(stripped).ifEmpty { groups.firstNotNullOfOrNull { genreHint(it).ifEmpty { null } }.orEmpty() }
    }
    fun source(tag: String, fallback: String) = when {
        tag.isNotBlank() -> "embedded"
        fallback.isNotBlank() -> "inferred"
        else -> ""
    }
    val hints = contextTags("$groupName/$stripped", category, genre)
    return Song(
        uri = uri,
        title = tags.title.trim().ifEmpty { parts?.get(2)?.trim() ?: stripped }.take(200),
        category = category ?: 1,
        album = tags.album.trim().take(128),
        artist = artist.take(128),
        genre = genre.take(128),
        track = index,
        groupName = groupName,
        albumSource = source(tags.album, ""),
        artistSource = source(tags.artist, artist),
        genreSource = source(tags.genre, genre),
        language = hints.language, contentType = hints.contentType, vocal = hints.vocal,
        tempo = hints.tempo, scene = hints.scene
    )
}

// User edits are kept apart from scanned values. Clearing an override exposes the native tag again.
internal fun Song.withTags(tags: CatalogTags, manual: Boolean): Song {
    fun use(value: String, existing: String) = value.isNotBlank() && (manual || existing.isBlank())
    val a = use(tags.album, album)
    val b = use(tags.artist, artist)
    val c = use(tags.genre, genre)
    fun choose(old: String, value: String) = if (use(value, old)) value else old
    val source = if (manual) "manual" else "ai"
    return copy(
        album = if (a) tags.album else album, albumSource = if (a) source else albumSource,
        artist = if (b) tags.artist else artist, artistSource = if (b) source else artistSource,
        genre = if (c) tags.genre else genre, genreSource = if (c) source else genreSource,
        language = choose(language, tags.language), contentType = choose(contentType, tags.contentType),
        vocal = choose(vocal, tags.vocal), tempo = choose(tempo, tags.tempo), scene = choose(scene, tags.scene),
        question = choose(question,tags.question), customQuestion = customQuestion || (manual && tags.question.isNotEmpty())
    )
}

internal data class CatalogStamp(val size: Long, val modified: Long, val path: String) {
    fun unchanged(previous: CatalogStamp?) = size > 0 && modified > 0 && this == previous
}

internal fun List<Song>.inPlayOrder(): List<Song> {
    class Row(val song: Song) {
        val group = natural(song.groupName)
        val album = natural(song.album)
        val title = natural(song.title)
    }
    return map(::Row).sortedWith(compareBy<Row>(
        { it.song.category }, { it.group }, { it.album },
        { if (it.song.track > 0) it.song.track else Int.MAX_VALUE }, { it.title }, { it.song.uri }
    )).map { it.song }
}
