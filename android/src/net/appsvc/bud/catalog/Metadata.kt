package net.appsvc.bud.catalog

import mobile.Mobile
import org.json.JSONArray
import org.json.JSONObject

/** Runs after a parent-initiated scan on the catalog executor.
 * Only short display labels enter a batch. URI mapping stays on Android.
 */
internal fun Library.completeMetadata(current:()->Boolean={true}){
    if(!current())return
    val clean=Regex("""[\p{Cc}:/\\]|(?i:%2f)""")
    fun label(s:String)=s.replace(clean," ").take(128).trim()
    val todo=songs().filter{it.needsTagging && (it.category==2 || it.genre.isBlank() || it.artist.isBlank() || it.album.isBlank() || it.scene.isBlank() || it.language.isBlank() || it.vocal.isBlank() || it.tempo.isBlank() || it.contentType.isBlank())}
    for(batch in todo.chunked(12)){
        if(!current() || Thread.currentThread().isInterrupted)return
        val a=JSONArray()
        for(item in batch)a.put(JSONObject().put("story",item.category==2).put("title",label(item.title)).put("album",label(item.album))
            .put("artist",label(item.artist)).put("genre",label(item.genre))
            .put("group",label(item.groupName.substringAfterLast('/'))))
        val replies=JSONArray(Mobile.classifyLocal(a.toString()))
        val byIndex=(0 until replies.length()).map{replies.getJSONObject(it)}
            .filter{it.optDouble("confidence",0.0)>=.85}.associateBy{it.getInt("index")}
        if(!current())return
        val db=writableDatabase
        db.beginTransaction()
        try{
            batch.forEachIndexed { i,item->
                val row=byIndex[i]
                suggestTags(item.uri,row?.optString("album").orEmpty(),row?.optString("artist").orEmpty(),row?.optString("genre").orEmpty(),
                    row?.optString("language").orEmpty(),row?.optString("content_type").orEmpty(),
                    row?.optString("vocal").orEmpty(),row?.optString("tempo").orEmpty(),row?.optString("scene").orEmpty(),row?.optString("question").orEmpty())
            }
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
}
