import net.appsvc.bud.catalog.Listening
import net.appsvc.bud.catalog.Song
import net.appsvc.bud.catalog.recommend

fun main() {
    fun kid(n: Int) = Song("uri-$n", "曲目$n", 0)
    val a = kid(1)
    val b = kid(2)
    val c = kid(3)
    val favorites = (4..10).map { kid(it).copy(favorite = true) }
    val others = listOf(a.copy(category=1), b.copy(category=2))
    check(recommend(others, emptyMap(), 42).isEmpty())
    check(recommend(listOf(a), emptyMap(), 42, 0).isEmpty())
    check(recommend(listOf(a,a,b), emptyMap(), 42).size == 2)
    val mixed = favorites + others + listOf(a,b,c)
    val queue = recommend(mixed, emptyMap(), 42, 4)
    check(queue.size == 4 && queue.all { it.category == 0 })
    check(queue.count { it.favorite } == 3)
    val high=(11..16).map(::kid)
    val rare=(17..27).map(::kid)
    val combined=favorites+high+rare
    val plays=(high+rare).associate { it.uri to Listening(plays=if(it in high) 40 else 2) }
    val balanced=recommend(combined,plays,42,10)
    check(balanced.count { it.favorite } == 4 && balanced.count { it in high } == 3 &&
          balanced.count { it in rare } == 3 && balanced.distinct().size == 10)
    val full=recommend(favorites+kid(28).copy(favorite=true)+high+rare,plays,24,20)
    check(full.size==20 && full.takeLast(10).count{it.favorite}==4)
    val mixedHistory=plays + (rare.first().uri to Listening())
    val draws=(1L..100L).map{recommend(combined,mixedHistory,it,10)}
    check(draws.any{rare.first() in it} && draws.any{rare.first() !in it})
    check(draws.all{batch->batch.any{it in rare && it!=rare.first()}})
    check(queue == recommend(mixed, emptyMap(), 42, 4))
    check((1L..20L).map { recommend(mixed,emptyMap(),it,1) }.distinct().size > 1)
    val tagged = b.copy(scene = "白天、磨耳朵")
    check((1L..80L).count{recommend(listOf(a,tagged),emptyMap(),it).first() == tagged}>40)
    check((1L..80L).count{recommend(listOf(a,b.copy(contentType="童谣")),emptyMap(),it).first().uri == b.uri}>40)
    check(recommend(listOf(a,b),mapOf(a.uri to Listening(plays=2)),2).first() == a)
    check(recommend(listOf(a,b),mapOf(a.uri to Listening(skips=1)),2).first() == b)
    val last = a.copy(favorite=true)
    check(recommend(listOf(last,b), mapOf(a.uri to Listening(plays=9,lastPlayed=5)),2).first() == b)
    val album = favorites.map { it.copy(album="春天") } + listOf(a.copy(album="秋天"))
    check(recommend(album, emptyMap(), 42, 3).map { it.album } == listOf("春天","秋天","春天"))
    check(recommend((1..100).map(::kid),emptyMap(),1).size == 20)
    println("PASS recommendations 4:3:3, all-heard and new tracks, feedback, recency, album rotation, exploration and limits")
}
