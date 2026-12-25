package net.appsvc.bud.learning

import net.appsvc.bud.catalog.Song

/** Reservoir sampling keeps constant extra space even for a large flat music folder. */
internal fun chooseRhyme(songs: List<Song>, word: String, previous: String, seed: Long): Song? {
    val rng = java.util.Random(seed)
    var best: Song? = null
    var rank = -1
    var count = 0
    for (song in songs) {
        if (song.category != 0) continue
        val match = word.isNotEmpty() && (word in song.title || word in song.album || word in song.groupName)
        val score = (if (match) 2 else 0) + (if (song.uri != previous) 1 else 0)
        if (score < rank) continue
        if (score > rank) { rank = score; count = 0 }
        if (rng.nextInt(++count) == 0) best = song
    }
    return best
}
