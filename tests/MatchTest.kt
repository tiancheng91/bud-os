import net.appsvc.bud.catalog.MusicFilter
import net.appsvc.bud.catalog.Song
import net.appsvc.bud.catalog.matchLibrary
import net.appsvc.bud.catalog.searchText

fun main() {
    val a = Song("content://tree/1", "小星星变奏曲", 1, "晚安 特别版", "Moon", "Classical")
    val b = Song("content://tree/2", "小星星", 0, "晚安", "芽芽", "童谣")
    val c = Song("content://tree/3", "小星星", 1, "晚安", "MOON", "Easy Listening")
    val d = Song("content://tree/4", "Rain", 1, "晚安", "Moon", "轻音乐")
    val e = Song("content://tree/5", "小星星的朋友", 2)
    val songs = listOf(a, b, c, d, e)

    fun expect(filter: MusicFilter, vararg expected: Song) {
        val actual = matchLibrary(songs, filter)
        check(actual == expected.toList()) { "filter=$filter actual=$actual" }
    }

    expect(MusicFilter())
    expect(MusicFilter(title = " 《 》 "))
    expect(MusicFilter(category = "unknown"))
    expect(MusicFilter(category = "kids", title = "../小星星"))
    expect(MusicFilter(album = "file:///data"))
    expect(MusicFilter(artist = "ＭＯＯＮ／"))
    expect(MusicFilter(genre = "%2e%2e%5c"))
    expect(MusicFilter(title = "tree"))
    expect(MusicFilter(title = "《小星星》"), b, c)
    expect(MusicFilter(title = "星星"), a, b, c, e)
    expect(MusicFilter(title = "小星星", category = "KIDS"), b)
    expect(MusicFilter(title = "小星星", artist = "mOoN"), c)
    expect(MusicFilter(album = "晚 安"), b, c, d)
    expect(MusicFilter(album = "晚安", category = "music"), c, d)
    expect(MusicFilter(artist = "moon"), a, c, d)
    expect(MusicFilter(genre = "轻音乐"), c, d)
    expect(MusicFilter(genre = "儿歌"), b)
    expect(MusicFilter(genre = "輕音樂", title = "星星"), c)
    expect(MusicFilter(genre = "古典音乐"), a)
    expect(MusicFilter(genre = "摇滚"))
    expect(MusicFilter(category = "故事"), e)
    expect(MusicFilter(title = "ＲＡＩＮ", album = "晚安", genre = "Light Music"), d)
    expect(MusicFilter(artist = "芽芽", category = "music"))
    val child=b.copy(favorite=true,language="英文",tempo="舒缓",scene="磨耳朵",groupName="启蒙/第一辑")
    val library=listOf(a,child,c,d)
    check(searchText(library,"收藏 舒缓 英文")==listOf(child))
    check(matchLibrary(library,MusicFilter(favorite=true,language="英文",scene="磨耳朵",album="第一辑"))==listOf(child))
    check(matchLibrary(library,MusicFilter(language="中文",scene="磨耳朵")).isEmpty())
    println("PASS local matching, category, genre, title ties, exact-first ranking and order")
}
