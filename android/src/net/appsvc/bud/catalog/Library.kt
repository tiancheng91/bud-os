package net.appsvc.bud.catalog

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc

class Library(private val ctx: Context, private val modelVersion: String = "v2") :
    SQLiteOpenHelper(ctx, "bud.db", null, 5) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE media(uri TEXT PRIMARY KEY,title TEXT,cat INTEGER)")
        db.execSQL("CREATE TABLE progress(uri TEXT PRIMARY KEY,ms INTEGER)")
        addMetadata(db)
        addTagging(db)
        addListening(db)
        addQuestions(db)
    }

    private fun addQuestions(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE media ADD COLUMN ai_question TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE manual_tags ADD COLUMN question TEXT NOT NULL DEFAULT ''")
    }

    private fun addListening(db: SQLiteDatabase) {
        for (field in listOf("language", "content_type", "vocal", "tempo", "scene")) {
            db.execSQL("ALTER TABLE media ADD COLUMN $field TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE media ADD COLUMN ai_$field TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE manual_tags ADD COLUMN $field TEXT NOT NULL DEFAULT ''")
        }
        db.execSQL("""CREATE TABLE listening(
            identity TEXT PRIMARY KEY, plays INTEGER NOT NULL, skips INTEGER NOT NULL, last_played INTEGER NOT NULL)""")
    }

    private fun addTagging(db: SQLiteDatabase) {
        for (field in listOf("group_name", "album_src", "artist_src", "genre_src",
            "ai_album", "ai_artist", "ai_genre", "ai_version")) {
            db.execSQL("ALTER TABLE media ADD COLUMN $field TEXT NOT NULL DEFAULT ''")
        }
        db.execSQL("CREATE TABLE favorites(identity TEXT PRIMARY KEY)")
        db.execSQL("""CREATE TABLE manual_tags(
            identity TEXT PRIMARY KEY, album TEXT NOT NULL, artist TEXT NOT NULL, genre TEXT NOT NULL)""")
    }

    private fun addMetadata(db: SQLiteDatabase) {
        for (field in listOf("album", "artist", "genre", "source_path")) {
            db.execSQL("ALTER TABLE media ADD COLUMN $field TEXT NOT NULL DEFAULT ''")
        }
        for (field in listOf("track", "size_bytes", "modified_ms")) {
            db.execSQL("ALTER TABLE media ADD COLUMN $field INTEGER NOT NULL DEFAULT 0")
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            addMetadata(db)
            // Keep the original rows for rollback and carry progress across a change
            // from a per-category grant to a single parent tree.
            val previous = db.rawQuery("SELECT uri,ms FROM progress", null).use {
                buildList { while (it.moveToNext()) add(it.getString(0) to it.getInt(1)) }
            }
            for ((uri, ms) in previous) {
                val key = progressKey(uri)
                if (key != uri) db.execSQL("INSERT OR IGNORE INTO progress VALUES(?,?)", arrayOf<Any>(key, ms))
            }
        }
        if (old < 3) {
            addTagging(db)
            // Version 2 could mistake a folder for an album. Re-read native metadata on next scan.
        }
        if (old < 4) {
            addListening(db)
            db.execSQL("UPDATE media SET modified_ms=0")
        }
        if (old < 5) addQuestions(db)
    }

    // Only an identity for SQLite. Open files with the granted Song.uri.
    private fun progressKey(raw: String): String {
        val uri = Uri.parse(raw)
        val authority = uri.authority ?: return raw
        if (uri.scheme != "content" || uri.pathSegments.firstOrNull() != "tree") return raw
        return try {
            Docs.buildDocumentUri(authority, Docs.getDocumentId(uri)).toString()
        } catch (_: IllegalArgumentException) {
            raw
        }
    }

    fun save(song: Song, ms: Int) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO progress VALUES(?,?)", arrayOf<Any>(progressKey(song.uri), ms))
    }

    fun position(song: Song) = readableDatabase.rawQuery("SELECT ms FROM progress WHERE uri=?", arrayOf(progressKey(song.uri))).use {
        if (it.moveToFirst()) it.getInt(0) else 0
    }

    fun setFavorite(uri: String, favorite: Boolean) {
        val key = arrayOf(progressKey(uri))
        if (favorite) writableDatabase.execSQL("INSERT OR IGNORE INTO favorites VALUES(?)", key)
        else writableDatabase.delete("favorites", "identity=?", key)
    }

    fun recordPlay(uri: String, skipped: Boolean, now: Long) {
        val id = progressKey(uri)
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR IGNORE INTO listening VALUES(?,0,0,0)", arrayOf(id))
            val column = if (skipped) "skips" else "plays"
            db.execSQL("UPDATE listening SET $column=$column+1,last_played=max(last_played,?) WHERE identity=?",
                arrayOf<Any>(now, id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun history(): Map<String, Listening> {
        val db = readableDatabase
        val known = mutableMapOf<String, Listening>()
        db.rawQuery("SELECT identity,plays,skips,last_played FROM listening", null).use {
            while (it.moveToNext()) known[it.getString(0)] = Listening(it.getInt(1), it.getInt(2), it.getLong(3))
        }
        if (known.isEmpty()) return emptyMap()
        val result = mutableMapOf<String, Listening>()
        db.rawQuery("SELECT uri FROM media", null).use {
            while (it.moveToNext()) {
                val uri = it.getString(0)
                result[uri] = known[progressKey(uri)] ?: continue
            }
        }
        return result
    }

    private fun android.database.Cursor.tagsAt(i: Int) = CatalogTags(
        album = getString(i), artist = getString(i+1), genre = getString(i+2),
        language = getString(i+3), contentType = getString(i+4), vocal = getString(i+5),
        tempo = getString(i+6), scene = getString(i+7)
    )

    fun songs(): List<Song> {
        val db = readableDatabase
        val favorites = mutableSetOf<String>()
        db.rawQuery("SELECT identity FROM favorites", null).use {
            while (it.moveToNext()) favorites.add(it.getString(0))
        }
        val manual = mutableMapOf<String, CatalogTags>()
        db.rawQuery("SELECT identity,album,artist,genre,language,content_type,vocal,tempo,scene,question FROM manual_tags", null).use {
            while (it.moveToNext()) manual[it.getString(0)] = it.tagsAt(1).copy(question=it.getString(9))
        }
        val sql = """SELECT uri,title,cat,album,artist,genre,track,group_name,album_src,artist_src,
            genre_src,ai_version,ai_album,ai_artist,ai_genre,ai_language,ai_content_type,ai_vocal,
            ai_tempo,ai_scene,language,content_type,vocal,tempo,scene,ai_question FROM media"""
        return db.rawQuery(sql, null).use {
            buildList {
                while (it.moveToNext()) {
                    val tagged = it.getString(11) == modelVersion
                    val uri = it.getString(0)
                    val key = if (favorites.isEmpty() && manual.isEmpty()) uri else progressKey(uri)
                    var song = Song(
                        uri, it.getString(1), it.getInt(2), it.getString(3),
                        it.getString(4), it.getString(5), it.getInt(6), it.getString(7),
                        it.getString(8), it.getString(9), it.getString(10),
                        needsTagging = !tagged, favorite = key in favorites,
                        language = it.getString(20), contentType = it.getString(21), vocal = it.getString(22),
                        tempo = it.getString(23), scene = it.getString(24)
                    )
                    val edit = manual[key]
                    if (edit != null) song = song.withTags(edit, manual = true)
                    if (tagged) song = song.withTags(it.tagsAt(12).copy(question=it.getString(25)), manual = false)
                    if (song.vocal == "纯音乐") song = song.copy(language = "")
                    add(song)
                }
            }.inPlayOrder()
        }
    }

    private fun clean(value: String) = value.trim().filterNot(Char::isISOControl).take(128)

    fun updateTags(uri: String, album: String, artist: String, genre: String,
                   language: String = "", contentType: String = "", vocal: String = "",
                   tempo: String = "", scene: String = "", question:String = "") {
        val key = progressKey(uri)
        val fields = arrayOf(key, clean(album), clean(artist), clean(genre),
            clean(language), clean(contentType), clean(vocal), clean(tempo), clean(scene), clean(question))
        if (fields.drop(1).all(String::isEmpty)) {
            writableDatabase.delete("manual_tags", "identity=?", arrayOf(key))
        } else {
            writableDatabase.execSQL("INSERT OR REPLACE INTO manual_tags VALUES(?,?,?,?,?,?,?,?,?,?)", fields)
        }
    }

    // The session serializes this update with scans. Replacing a changed media row
    // drops its previous suggestions without touching parental edits or progress.
    fun suggestTags(uri: String, album: String, artist: String, genre: String,
                    language: String = "", contentType: String = "", vocal: String = "",
                    tempo: String = "", scene: String = "", question:String = "") {
        require(modelVersion.isNotBlank())
        writableDatabase.execSQL("""UPDATE media SET ai_album=?,ai_artist=?,ai_genre=?,
            ai_language=?,ai_content_type=?,ai_vocal=?,ai_tempo=?,ai_scene=?,ai_question=?,ai_version=?
            WHERE uri=? AND ai_version<>?""",
            arrayOf(clean(album), clean(artist), clean(genre), clean(language), clean(contentType),
                    clean(vocal), clean(tempo), clean(scene), clean(question), modelVersion, uri, modelVersion))
    }

    /** Both scan modes run on the session's single I/O executor. */
    fun scan(root: Uri, cat: Int,current:()->Boolean={true}) {
        require(cat in 0..2)
        refresh(root, cat,current)
    }

    fun scanRoot(root: Uri,current:()->Boolean={true}) = refresh(root, null,current)

    private fun stamps(category: Int?): MutableMap<String, CatalogStamp> {
        val prior = mutableMapOf<String, CatalogStamp>()
        val where = if (category == null) "" else " WHERE cat=?"
        val args = category?.let { arrayOf(it.toString()) }
        readableDatabase.rawQuery("SELECT uri,size_bytes,modified_ms,source_path FROM media$where", args).use {
            while (it.moveToNext()) prior[it.getString(0)] = CatalogStamp(it.getLong(1), it.getLong(2), it.getString(3))
        }
        return prior
    }

    private fun refresh(root: Uri, category: Int?,current:()->Boolean) {
        val existing = stamps(category)
        val changed = mutableListOf<Pair<Song, CatalogStamp>>()
        val cols = arrayOf(Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_DISPLAY_NAME, Doc.COLUMN_MIME_TYPE,
            Doc.COLUMN_SIZE, Doc.COLUMN_LAST_MODIFIED)
        val queue = ArrayDeque<Pair<String, CatalogFolder>>()
        val seen = mutableSetOf<String>()
        var count = 0
        queue.add(Docs.getTreeDocumentId(root) to CatalogFolder(category))
        while (queue.isNotEmpty()) {
            val (parent, folder) = queue.removeFirst()
            if (!seen.add(parent)) continue
            check(seen.size <= 512 && current() && !Thread.currentThread().isInterrupted)
            val query = Docs.buildChildDocumentsUriUsingTree(root, parent)
            checkNotNull(ctx.contentResolver.query(query, cols, null, null, null)).use { cursor ->
                val extras = cursor.extras
                check(!extras.getBoolean(Docs.EXTRA_LOADING) && !extras.containsKey(Docs.EXTRA_ERROR))
                while (cursor.moveToNext()) {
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
                    check(++count <= 5000 && current() && !Thread.currentThread().isInterrupted)
                    val uri = Docs.buildDocumentUriUsingTree(root, id)
                    val path = "${folder.category ?: 1}/${folder.groupName}/$name"
                    val stamp = CatalogStamp(cursor.getLong(3), cursor.getLong(4), path)
                    val key = uri.toString()
                    if (stamp.unchanged(existing.remove(key))) continue
                    val tags = readTags(uri)
                    changed.add(folder.song(key, name, tags ?: CatalogTags()) to
                        if (tags == null) stamp.copy(modified = 0) else stamp)
                }
            }
        }
        check(current() && !Thread.currentThread().isInterrupted)
        if (existing.isEmpty() && changed.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (uri in existing.keys) db.delete("media", "uri=?", arrayOf(uri))
            for ((song, stamp) in changed) {
                check(current())
                db.execSQL("""INSERT OR REPLACE INTO media
                    (uri,title,cat,album,artist,genre,track,size_bytes,modified_ms,source_path,
                     group_name,album_src,artist_src,genre_src,language,content_type,vocal,tempo,scene)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                    arrayOf<Any>(song.uri, song.title, song.category, song.album, song.artist, song.genre,
                        song.track, stamp.size, stamp.modified, stamp.path, song.groupName,
                        song.albumSource, song.artistSource, song.genreSource, song.language, song.contentType,
                        song.vocal, song.tempo, song.scene))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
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
