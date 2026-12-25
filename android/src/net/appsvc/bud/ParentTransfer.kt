package net.appsvc.bud

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.*
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.Executors
import mobile.*
import org.json.JSONArray

/** One visible, PIN-authorized Wi-Fi session. No routes for file readback, rename or deletion. */
class ParentTransfer(private val home: Activity, private val session:Session, private val root:Uri) : MediaStore {
    private val handler=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private val network=home.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val resolver=home.contentResolver
    @Volatile private var closed=false
    @Volatile private var manager:Manager?=null
    private var dialog:AlertDialog?=null
    private val names=listOf("儿歌","音乐","故事")
    private val folder=File(home.cacheDir,"incoming")

    // Group completed files into one scan after a quiet interval or when the page closes.
    private val dirty=java.util.concurrent.atomic.AtomicBoolean()
    private val flush=Runnable {
        if(dirty.getAndSet(false)&&!session.asleep)session.scan(root,-1)
    }
    private fun wifi():String?{
        val net=network.activeNetwork ?: return null
        if(network.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)!=true)return null
        return network.getLinkProperties(net)?.linkAddresses?.map{it.address}
            ?.firstOrNull{it is Inet4Address && it.isSiteLocalAddress}?.hostAddress
    }
    fun open(){
        val ip=wifi()
        dialog=AlertDialog.Builder(home).setTitle("家长传歌").setMessage("正在打开…")
            .setNegativeButton("关闭",null).setOnDismissListener{close()}.show()
        if(ip==null){dialog?.setMessage("请连接家庭 Wi-Fi");return}
        io.execute{
            runCatching {
                folder.mkdirs()
                val m=Mobile.openManager(ip,folder.path,this)
                manager=m
                if(closed){m.close();return@execute}
                handler.post {
                    if(closed)return@post
                    dialog?.setMessage(m.address()+"\n临时码  "+m.code()+"\n限 5 分钟，仅可信 Wi-Fi。HTTP 明文，离开即关闭。")
                    handler.post(object:Runnable{
                        override fun run(){
                            if(closed)return
                            if(!m.active()||wifi()!=ip||session.asleep)close()
                            else handler.postDelayed(this,1000)
                        }
                    })
                }
            }.onFailure {handler.post {if(!closed)dialog?.setMessage("服务不可用，请检查无线网络")}}
        }
    }
    fun close(){
        if(closed)return
        closed=true
        dialog?.dismiss()
        handler.removeCallbacksAndMessages(null)
        flush.run()
        io.execute{manager?.close()}
        io.shutdown()
    }
    override fun catalog():String {
        if(closed)return "[]"
        val rows=JSONArray()
        session.songs.forEach {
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
            val dir=child(parent,names[idx]) ?: checkNotNull(Docs.createDocument(resolver,parent,Doc.MIME_TYPE_DIR,names[idx]))
            check(child(dir,name)==null)
            val output=checkNotNull(Docs.createDocument(resolver,dir,mime,name))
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
