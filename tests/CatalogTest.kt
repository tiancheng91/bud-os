import net.appsvc.bud.catalog.CatalogFolder
import net.appsvc.bud.catalog.CatalogStamp
import net.appsvc.bud.catalog.CatalogTags
import net.appsvc.bud.catalog.inPlayOrder
import net.appsvc.bud.catalog.isAudio
import net.appsvc.bud.catalog.song
import net.appsvc.bud.catalog.withTags

fun main() {
    val root = CatalogFolder()
    check(root.song("f", "一首歌.mp3", CatalogTags()).category == 1)
    check(root.child("其他")!!.category == 1)
    val music = root.child("音乐")!!
    check(root.child("儿歌")!!.category == 0 && root.child("故事")!!.category == 2)
    check(music.child(".cache") == null)
    val album = music.child("轻音乐")!!.child("春天")!!
    val fallback = album.song("file:a", "03 - 花儿.mp3", CatalogTags())
    check(fallback.groupName == "轻音乐/春天" && fallback.album == "" && fallback.track == 3)
    check(fallback.genre == "轻音乐" && fallback.genreSource == "inferred")
    val tagged = album.song("file:b","09 - 文本.flac",CatalogTags("原题","原专辑","作曲者","古典","2/10"))
    check(tagged.track == 2 && tagged.album == "原专辑" && tagged.artist == "作曲者")
    check(tagged.genre == "古典" && tagged.genreSource == "embedded")
    val folder = root.child("通勤收藏")!!.child("第二季")!!.child("歌手：阿明")!!
    val piano = folder.song("file:c","月亮（钢琴版）.mp3", CatalogTags())
    check(piano.groupName == "通勤收藏/第二季/歌手：阿明" && piano.genre == "钢琴" && piano.artist == "阿明")
    val vocal = music.song("file:d", "03 - 小花 - 睡前摇篮曲.mp3", CatalogTags())
    check(vocal.artist == "小花" && vocal.genre == "摇篮曲" && vocal.title == "睡前摇篮曲")
    val personal = root.child("我的最爱")!!.song("file:e", "月亮.mp3", CatalogTags())
    check(personal.artist == "" && personal.genre == "" && personal.album == "" && personal.groupName == "我的最爱")
    val edit = CatalogTags(artist="爸爸", album="睡前故事")
    val ai = CatalogTags(artist="自动", genre="摇滚", album="荐")
    val corrected = piano.copy(favorite=true).withTags(edit, manual=true).withTags(ai, manual=false)
    check(corrected.favorite && corrected.artist == "爸爸" && corrected.genre == "钢琴" && corrected.album == "睡前故事")
    check(corrected.albumSource == "manual" && corrected.genreSource == "inferred")
    check(personal.withTags(ai, manual=false).genreSource == "ai")
    check(tagged.withTags(ai, manual=false) == tagged)
    check(root.song("p","英文·纯音乐.mp3",CatalogTags()).language.isEmpty())
    check(root.song("n","中文 英文.mp3",CatalogTags()).language.isEmpty())
    val french = root.child("法语磨耳朵")!!.song("c","欢快童谣.mp3",CatalogTags())
    check(french.language == "其他" && french.scene == "磨耳朵" && french.tempo == "欢快" && french.contentType == "童谣")
    val night = root.child("故事")!!.child("睡前")!!.song("b","中英双语朗读.mp3",CatalogTags())
    check(night.contentType == "故事" && night.language == "双语" && night.vocal == "人声" && night.scene == "睡前")
    check(personal.language.isEmpty() && personal.tempo.isEmpty())
    val rated = night.withTags(CatalogTags(language="中文", tempo="舒缓"), manual=false)
    check(rated.language == "双语" && rated.tempo == "舒缓")
    check(rated.withTags(CatalogTags(scene="游戏"), manual=true).scene == "游戏")
    val two = fallback.copy(track = 2)
    val ten = fallback.copy(track = 10)
    check(listOf(ten,two,fallback).inPlayOrder() == listOf(two,fallback,ten))
    check(isAudio("音乐.FLAC","") && isAudio("a", "audio/mpeg") && !isAudio("封面.jpg","image/jpeg"))
    val stamp = CatalogStamp(1,2,"a")
    check(stamp.unchanged(stamp) && !stamp.unchanged(null))
    check(!stamp.unchanged(stamp.copy(modified=12)))
    check(!stamp.unchanged(stamp.copy(path="b")))
    val unknown=stamp.copy(modified=0)
    check(!unknown.unchanged(unknown))
    println("PASS catalog folders, metadata precedence, manual edits, AI fill, natural order, incremental stamps")
}
