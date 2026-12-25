package net.appsvc.bud.catalog

data class Song(
    val uri: String, val title: String, val category: Int,
    val album: String = "", val artist: String = "", val genre: String = "", val track: Int = 0,
    val groupName: String = "", val albumSource: String = "",
    val artistSource: String = "", val genreSource: String = "",
    val needsTagging: Boolean = true, val favorite: Boolean = false,
    val language: String = "", val contentType: String = "", val vocal: String = "",
    val tempo: String = "", val scene: String = "",
    val question:String = "", val customQuestion:Boolean = false
)
private val digits = Regex("[0-9]+")
fun natural(title: String) = digits.replace(title.lowercase()) { it.value.padStart(15, '0') }
