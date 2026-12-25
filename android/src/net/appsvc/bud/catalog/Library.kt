package net.appsvc.bud.catalog

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import mobile.Mobile
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable

/** Android owns SAF and tag extraction. The Go store owns all SQLite statements. */
class Library(private val ctx: Context, modelVersion: String = "v2") : Closeable {
    private val handle = lazy {
        val file = ctx.getDatabasePath("bud.db")
        file.parentFile?.mkdirs()
        Mobile.openCatalog(file.absolutePath, modelVersion)
    }
    private val store get() = handle.value

    override fun close() { if (handle.isInitialized()) store.close() }

    fun save(song: Song, ms: Int) = store.save(song.uri, ms)
    fun position(song: Song) = store.position(song.uri)
    fun setFavorite(uri: String, favorite: Boolean) = store.favorite(uri, favorite)
    fun recordPlay(uri: String, skipped: Boolean, now: Long) = store.recordPlay(uri, skipped, now)

    // One bounded page per JNI call. The session still keeps its sorted playback snapshot.
    private fun rows(page: (String) -> String, consume: (JSONObject) -> Unit) {
        var after = ""
        while (true) {
            val records = JSONArray(page(after))
            if (records.length() == 0) return
            for (i in 0 until records.length()) consume(records.getJSONObject(i))
            after = records.getJSONObject(records.length() - 1).getString("uri")
        }
    }

    fun history(): Map<String, Listening> = buildMap {
        rows(store::history) { r ->
            put(r.getString("uri"), Listening(r.getInt("plays"), r.getInt("skips"), r.getLong("last")))
        }
    }

    fun songs(): List<Song> = buildList {
        rows(store::songs) { r ->
            add(Song(
                uri = r.getString("uri"), title = r.getString("title"), category = r.getInt("cat"),
                album = r.optString("album"), artist = r.optString("artist"), genre = r.optString("genre"),
                track = r.optInt("track"), groupName = r.optString("group"),
                albumSource = r.optString("album_src"), artistSource = r.optString("artist_src"),
                genreSource = r.optString("genre_src"), needsTagging = r.optBoolean("pending"),
                favorite = r.optBoolean("favorite"), language = r.optString("language"),
                contentType = r.optString("content_type"), vocal = r.optString("vocal"),
                tempo = r.optString("tempo"), scene = r.optString("scene"),
                question = r.optString("question"), customQuestion = r.optBoolean("custom")
            ))
        }
    }.inPlayOrder()

    private fun tags(album: String, artist: String, genre: String, language: String, contentType: String,
                     vocal: String, tempo: String, scene: String, question: String) =
        JSONObject().put("album", album).put("artist", artist).put("genre", genre)
            .put("language", language).put("content_type", contentType).put("vocal", vocal)
            .put("tempo", tempo).put("scene", scene).put("question", question)

    fun updateTags(uri: String, album: String, artist: String, genre: String,
                   language: String = "", contentType: String = "", vocal: String = "",
                   tempo: String = "", scene: String = "", question: String = "") =
        store.setTags(uri, tags(album, artist, genre, language, contentType, vocal, tempo, scene, question).toString(), false)

    fun suggestTags(uri: String, album: String, artist: String, genre: String,
                    language: String = "", contentType: String = "", vocal: String = "",
                    tempo: String = "", scene: String = "", question: String = "") =
        store.setTags(uri, tags(album, artist, genre, language, contentType, vocal, tempo, scene, question).toString(), true)

    internal fun tagNext(after: String): String = store.tagNext(after)

    private fun encode(song: Song) = with(song) {
        tags(album, artist, genre, language, contentType, vocal, tempo, scene, question)
            .put("uri", uri).put("title", title).put("cat", category).put("track", track)
            .put("group", groupName).put("album_src", albumSource)
            .put("artist_src", artistSource).put("genre_src", genreSource)
    }

    internal fun upsert(song: Song) = store.upsert(encode(song).toString())
    internal fun remove(uri: String) = store.remove(uri)
    internal fun clearHistory(uri: String) = store.clearHistory(uri)

    fun scan(root: Uri, cat: Int, current: () -> Boolean = { true }) {
        require(cat in 0..2)
        refresh(root, cat, current)
    }
    fun scanRoot(root: Uri, current: () -> Boolean = { true }) = refresh(root, null, current)

    private data class Document(val uri: Uri, val folder: CatalogFolder, val name: String, val stamp: CatalogStamp) {
        fun describe(row: JSONObject, retry: Boolean = false) = row.put("uri", uri.toString())
            .put("size", stamp.size).put("modified", if (retry) 0L else stamp.modified).put("path", stamp.path)
    }

    // Only changed files incur media extraction. A cancelled, partial or failed
    // traversal never publishes its temporary rows to the active catalog.
    private fun refresh(root: Uri, category: Int?, current: () -> Boolean) {
        fun ensureActive() = check(current() && !Thread.currentThread().isInterrupted)
        val cols = arrayOf(Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_DISPLAY_NAME, Doc.COLUMN_MIME_TYPE,
            Doc.COLUMN_SIZE, Doc.COLUMN_LAST_MODIFIED)
        val queue = ArrayDeque<Pair<String, CatalogFolder>>()
        val seen = mutableSetOf<String>()
        var count = 0
        queue.add(Docs.getTreeDocumentId(root) to CatalogFolder(category))
        val batch = ArrayList<Document>(32)
        val scan = store.begin(category ?: -1)
        fun flush() {
            if (batch.isEmpty()) return
            ensureActive()
            val stamps = JSONArray()
            for (doc in batch) stamps.put(doc.describe(JSONObject()))
            val changed = JSONArray(scan.changed(stamps.toString()))
            val items = JSONArray()
            for (i in 0 until changed.length()) {
                ensureActive()
                val doc = batch[changed.getInt(i)]
                val tags = readTags(doc.uri)
                val song = doc.folder.song(doc.uri.toString(), doc.name, tags ?: CatalogTags())
                items.put(doc.describe(encode(song), retry = tags == null))
            }
            if (items.length() > 0) scan.stage(items.toString())
            batch.clear()
        }
        try {
            while (queue.isNotEmpty()) {
                val (parent, folder) = queue.removeFirst()
                if (!seen.add(parent)) continue
                ensureActive()
                val query = Docs.buildChildDocumentsUriUsingTree(root, parent)
                checkNotNull(ctx.contentResolver.query(query, cols, null, null, null)).use { cursor ->
                    val extras = cursor.extras
                    check(!extras.getBoolean(Docs.EXTRA_LOADING) && !extras.containsKey(Docs.EXTRA_ERROR))
                    while (cursor.moveToNext()) {
                        ensureActive()
                        val id = cursor.getString(0)
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2) ?: ""
                        if (mime == Doc.MIME_TYPE_DIR) {
                            val child = folder.child(name) ?: continue
                            check(queue.size + seen.size < 512)
                            queue.add(id to child)
                            continue
                        }
                        if (!isAudio(name, mime)) continue
                        check(++count <= 5000)
                        val uri = Docs.buildDocumentUriUsingTree(root, id)
                        val path = "${folder.category ?: 1}/${folder.groupName}/$name"
                        val stamp = CatalogStamp(cursor.getLong(3), cursor.getLong(4), path)
                        batch.add(Document(uri, folder, name, stamp))
                        if (batch.size == 32) flush()
                    }
                }
            }
            flush()
            ensureActive()
            scan.commit()
        } finally {
            scan.abort()
        }
    }
    private fun readTags(uri: Uri): CatalogTags? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(ctx, uri)
            fun tag(key: Int) = retriever.extractMetadata(key).orEmpty()
            return CatalogTags(
                tag(MediaMetadataRetriever.METADATA_KEY_TITLE),
                tag(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                tag(MediaMetadataRetriever.METADATA_KEY_ARTIST).ifBlank {
                    tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                },
                tag(MediaMetadataRetriever.METADATA_KEY_GENRE),
                tag(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
            )
        } catch (e: SecurityException) {
            throw e
        } catch (_: RuntimeException) {
            // Unsupported metadata or damaged audio. Retry at the next rescan.
            return null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
