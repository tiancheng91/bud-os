package net.appsvc.bud.parent

import net.appsvc.bud.Session

import android.app.Activity
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.*
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.Executors
import mobile.*
import org.json.JSONArray

internal fun Activity.wifiAddress(): String? {
    val network = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val net=network.activeNetwork ?: return null
    if(network.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)!=true)return null
    return network.getLinkProperties(net)?.linkAddresses?.map{it.address}
        ?.firstOrNull{it is Inet4Address && it.isSiteLocalAddress}?.hostAddress
}

/** One visible, PIN-authorized Wi-Fi session. No routes for file readback, rename or deletion. */
class ParentTransfer(private val home: Activity, private val session:Session, private val root:Uri) : MediaStore {
    private val handler=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private val resolver=home.contentResolver
    @Volatile private var closed=false
    @Volatile private var manager:Manager?=null
    data class Link(val address:String, val code:String)
    data class Status(val text:String, val link:Link?=null, val seconds:Int=0, val received:Int=0)
    private var message: ((Status) -> Unit)? = null
    private val received = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var connected = false
    private val names=listOf("儿歌","音乐","故事")
    private val folder=File(home.cacheDir,"incoming")

    // Group completed files into one scan after a quiet interval or when the page closes.
    private val dirty=java.util.concurrent.atomic.AtomicBoolean()
    private val flush=Runnable {
        if(dirty.getAndSet(false)&&!session.asleep)session.scan(root,-1)
    }
    fun open(update: (Status) -> Unit){
        val ip=home.wifiAddress()
        message=update
        if(ip==null){update(Status("请先连接家庭 Wi-Fi"));return}
        io.execute{
            runCatching {
                folder.mkdirs()
                val m=Mobile.openManager(ip,folder.path,this)
                manager=m
                if(closed){m.close();return@execute}
                val end=SystemClock.elapsedRealtime()+300_000L
                val link=Link(m.address(),m.code())
                handler.post(object:Runnable{
                    override fun run(){
                        if(closed)return
                        val remaining=((end-SystemClock.elapsedRealtime()+999)/1000).toInt()
                        if(remaining<=0 || !m.active() || home.wifiAddress()!=ip || session.asleep) {
                            close()
                            return
                        }
                        message?.invoke(Status(if(connected) "已连接" else "等待连接", link, remaining, received.get()))
                        handler.postDelayed(this,1000)
                    }
                })
            }.onFailure {
                manager?.close()
                handler.post { if(!closed)message?.invoke(Status("服务不可用，请检查无线网络")) }
            }
        }
    }
    fun close(){
        if(closed)return
        closed=true
        message?.invoke(Status("传歌已关闭"))
        message=null
        handler.removeCallbacksAndMessages(null)
        flush.run()
        io.execute{manager?.close()}
        io.shutdown()
    }
    override fun catalog():String {
        if(closed)return "[]"
        connected = true
        val rows=JSONArray()
        session.allSongs.forEach {
            rows.put(listOf(names[it.category],it.title,it.artist,it.album,it.genre).filter(String::isNotBlank).joinToString(" · "))
        }
        return rows.toString()
    }
    private fun child(parent:Uri,name:String):Uri?{
        val children=Docs.buildChildDocumentsUriUsingTree(root,Docs.getDocumentId(parent))
        checkNotNull(resolver.query(children,arrayOf(Doc.COLUMN_DISPLAY_NAME,Doc.COLUMN_DOCUMENT_ID),null,null,null)).use {
            while(it.moveToNext())if(it.getString(0).equals(name,true))return Docs.buildDocumentUriUsingTree(root,it.getString(1))
        }
        return null
    }
    override fun importFile(temporary:String,category:String,name:String):Boolean{
        if(closed)return false
        var created:Uri?=null
        return runCatching{
            // Never concatenate a path into a content URI. Each segment must
            // be a child under the parent-approved tree.
            val parts = name.split('/')
            check(parts.size in 1..9 && parts.all {
                it.isNotBlank() && it == it.trim() && !it.startsWith('.') && !it.contains("..") &&
                    !it.contains('\\') && !it.contains(':') && it.none(Char::isISOControl)
            })
            val fileName = parts.last()
            val input=File(temporary)
            check(input.canonicalFile.parentFile==folder.canonicalFile)
            val idx=listOf("kids","music","story").indexOf(category)
            val mime=when(name.substringAfterLast('.').lowercase()){
                "mp3"->"audio/mpeg";"m4a"->"audio/mp4";"ogg"->"audio/ogg"
                "wav"->"audio/wav";"flac"->"audio/flac";else->error("type")
            }
            val meta=MediaMetadataRetriever()
            try {
                meta.setDataSource(input.path)
                check(meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)=="yes")
                check(meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)!="yes")
            }finally{meta.release()}
            check(!closed && manager?.active()==true)
            val parent=Docs.buildDocumentUriUsingTree(root,Docs.getTreeDocumentId(root))
            var dir=parent
            for (segment in listOf(names[idx]) + parts.dropLast(1)) {
                check(!closed && manager?.active()==true)
                dir=child(dir,segment) ?: checkNotNull(Docs.createDocument(resolver,dir,Doc.MIME_TYPE_DIR,segment))
                check(resolver.getType(dir)==Doc.MIME_TYPE_DIR)
            }
            check(child(dir,fileName)==null && !closed && manager?.active()==true)
            val output=checkNotNull(Docs.createDocument(resolver,dir,mime,fileName))
            created=output
            checkNotNull(resolver.openOutputStream(output,"w")).use{out->
                input.inputStream().use { src->
                    val b=ByteArray(32768)
                    while(true){
                        check(!closed && manager?.active()==true)
                        val n=src.read(b);if(n<0)break
                        out.write(b,0,n)
                    }
                }
            }
            received.incrementAndGet()
            dirty.set(true)
            handler.post {
                handler.removeCallbacks(flush)
                if(closed)flush.run() else handler.postDelayed(flush,8000)
            }
            true
        }.getOrElse{
            created?.let{runCatching{Docs.deleteDocument(resolver,it)}}
            false
        }
    }
}
