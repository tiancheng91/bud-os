package net.appsvc.bud.catalog

import org.json.JSONArray
import org.json.JSONObject

// Only compact human-readable metadata may cross the model boundary.
internal fun selectMusic(songs:List<Song>, p:JSONObject, play:(List<Song>)->Unit):String {
    val q=MusicFilter(p.optString("title"),p.optString("album"),p.optString("artist"),p.optString("genre"),p.optString("category"),
        p.optBoolean("favorite"),p.optString("language"),p.optString("content_type"),
        p.optString("vocal"),p.optString("tempo"),p.optString("scene"))
    val search=p.optString("op")=="search_library"
    val hits=if(search && q==MusicFilter())songs else matchLibrary(songs,q)
    val ambiguous=(q.title.isNotEmpty() && hits.size>1) ||
        (q.album.isNotEmpty() && hits.any{it.album.ifBlank{it.groupName}!=hits.first().album.ifBlank{hits.first().groupName}}) ||
        (q.artist.isNotEmpty() && hits.any{it.artist!=hits.first().artist})
    val status=when{
        hits.isEmpty()->"empty"
        search->"matches"
        ambiguous->"ambiguous"
        else->{play(hits);"pending"}
    }
    val reply=JSONObject().put("count",hits.size).put("status",status)
    val sample=JSONArray()
    for(item in hits.take(3)){
        val text=listOf(item.title,item.album,item.artist,item.genre).filter(String::isNotBlank).joinToString(" · ")
        sample.put(text.filter{it.code>=32 && it!='\\' && it!='/'}.take(26))
    }
    reply.put("items",sample)
    if(reply.toString().toByteArray().size>500)reply.remove("items")
    return reply.toString()
}
