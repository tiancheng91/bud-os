package net.appsvc.bud.parent

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import org.json.JSONArray
import java.util.concurrent.Executor

internal data class ConversationEntry(val at:Long, val question:String, val response:String)

/** One private, bounded store. Never used to build prompts or transfer files. */
internal class ConversationHistory(context:Context, private val io:Executor, private val main:Handler) :
    SQLiteOpenHelper(context,"dialogue.db",null,1) {
    private val prefs=context.getSharedPreferences("bud",0)
    private val cipher=DeviceCipher("net.appsvc.bud.conversations.v1")
    val enabled get()=prefs.getBoolean("retainDialogue",false)
    @Volatile var failed=false
        private set
    private var generation=0L
    private var pending:Pair<Long,String>?=null

    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE turns(id INTEGER PRIMARY KEY, sealed BLOB NOT NULL)")
    }
    override fun onUpgrade(db:SQLiteDatabase, old:Int, new:Int)=Unit

    fun enable(value:Boolean){
        pending=null
        prefs.edit().putBoolean("retainDialogue",value).apply()
    }
    fun cancel(){ pending=null }
    fun begin(id:Long, question:String) {
        pending=if(enabled && question.isNotBlank()) id to question else null
    }
    fun finish(id:Long, response:String) {
        val first=pending ?: return
        if(first.first!=id)return
        pending=null
        if(!enabled || response.isBlank())return
        val at=System.currentTimeMillis()
        io.execute {
            runCatching {
                val bytes=JSONArray().put(at).put(first.second).put(response).toString().toByteArray()
                val blob=try { cipher.seal(bytes) } finally { bytes.fill(0) }
                val db=writableDatabase
                db.beginTransaction()
                try {
                    db.insertOrThrow("turns",null,ContentValues().apply{ put("sealed",blob) })
                    db.execSQL("DELETE FROM turns WHERE id NOT IN (SELECT id FROM turns ORDER BY id DESC LIMIT 50)")
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }.onFailure { failed=true }
        }
    }
    fun recent(callback:(List<ConversationEntry>?)->Unit){
        val token=generation
        io.execute {
            val result=runCatching {
                readableDatabase.rawQuery("SELECT sealed FROM turns ORDER BY id DESC LIMIT 50",null).use { rows ->
                    buildList {
                        while(rows.moveToNext()){
                            val bytes=cipher.open(rows.getBlob(0))
                            try {
                                val a=JSONArray(String(bytes,Charsets.UTF_8))
                                add(ConversationEntry(a.getLong(0),a.getString(1),a.getString(2)))
                            } finally {bytes.fill(0)}
                        }
                    }
                }
            }.getOrNull()
            main.post { if(token==generation)callback(result) }
        }
    }
    fun clear(callback:(Boolean)->Unit){
        generation++
        pending=null
        io.execute {
            val ok=runCatching {
                writableDatabase.delete("turns",null,null)
                cipher.clear()
                failed=false
            }.isSuccess
            main.post { callback(ok) }
        }
    }
}
