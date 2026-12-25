package net.appsvc.bud.catalog

import kotlin.random.Random

data class Listening(val plays: Int = 0, val skips: Int = 0, val lastPlayed: Long = 0L)

private const val LIKED = 0
private const val OFTEN = 1
private const val RARE = 2
private val pattern = intArrayOf(LIKED,OFTEN,RARE,LIKED,OFTEN,LIKED,RARE,OFTEN,LIKED,RARE)

/** A batch draws without replacement. Only the three pools and the seed affect the mix. */
fun recommend(
    songs: List<Song>,
    history: Map<String, Listening>,
    seed: Long,
    limit: Int = 20
): List<Song> {
    if (limit <= 0) return emptyList()
    val pool = songs.filter { it.category == 0 }.distinctBy { it.uri }
    if (pool.isEmpty()) return emptyList()

    val random = Random(seed)
    fun count(s: Song): Int {
        val h = history[s.uri] ?: return 0
        return (h.plays - h.skips).coerceAtLeast(0)
    }
    // Favorites occupy a single lane. Split the rest at the upper third of
    // effective starts. Zero-count tracks always remain eligible for discovery.
    val rest = pool.filterNot { it.favorite }
    val frequent = rest.filter { count(it) > 0 }.shuffled(random)
        .sortedByDescending(::count).take((rest.size + 2) / 3).mapTo(hashSetOf()) { it.uri }
    val recent = pool.mapNotNull { history[it.uri]?.lastPlayed }.filter { it > 0L }
        .distinct().sortedDescending().take(3)
    val lanes = Array(3) { ArrayList<Song>() }
    val scores = HashMap<String,Int>()
    for (song in pool) {
        val h = history[song.uri] ?: Listening()
        val lane = when {
            song.favorite -> LIKED
            song.uri in frequent -> OFTEN
            else -> RARE
        }
        lanes[lane].add(song)
        // Randomness can outweigh the small first-play bonus. A seldom-played
        // track is still eligible when many unheard files have just arrived.
        var points = random.nextInt(8)
        if ("磨耳朵" in song.scene) points += 4
        if ("童谣" in song.contentType || "童谣" in song.genre) points += 2
        if (lane == RARE) {
            points -= count(song).coerceAtMost(3)
            if (h.plays == 0 && h.skips == 0) points++
        } else points += count(song).coerceAtMost(20)
        points -= 6 * h.skips.coerceIn(0,4)
        points -= when (recent.indexOf(h.lastPlayed)) { 0 -> 40; 1 -> 12; 2 -> 6; else -> 0 }
        scores[song.uri] = points
    }
    val result = ArrayList<Song>(minOf(pool.size, limit))
    while (result.size < minOf(pool.size, limit)) {
        val wanted = pattern[result.size % pattern.size]
        val lane = lanes[wanted].ifEmpty { lanes.maxBy { it.size } }
        val best = lane.maxBy { scores.getValue(it.uri) }
        result.add(best)
        lane.remove(best)
    }
    // Reorder within a block so the mix remains intact even for small catalogs.
    fun group(s: Song) = s.album.ifBlank { s.groupName }
    for (i in result.indices) {
        val end = minOf(result.size, (i / pattern.size + 1) * pattern.size)
        val previous = if (i == 0) "" else group(result[i - 1])
        fun repeat(s: Song) = if (i == 0) {
            recent.isNotEmpty() && history[s.uri]?.lastPlayed == recent.first()
        } else previous.isNotBlank() && previous.equals(group(s), ignoreCase = true)
        if (!repeat(result[i])) continue
        val j = (i+1 until end).firstOrNull { !repeat(result[it]) } ?: continue
        java.util.Collections.swap(result, i, j)
    }
    return result
}
