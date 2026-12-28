package net.appsvc.bud.learning

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.net.URL
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

/** Serialized disk access. Network work cannot block opening an offline lesson. */
internal object CourseStore {
    val disk=Executors.newSingleThreadExecutor()
    private val busy=java.util.concurrent.atomic.AtomicBoolean()
    private fun file(c:Context,s:FamilyPlay.Stage)=AtomicFile(File(c.filesDir,"course-${s.start}.tsv"))
    private fun core(c:Context,s:FamilyPlay.Stage)=c.assets.open("courses/${s.start}.tsv").use {
        CoursePack.parse(CoursePack.bytes(it),s)
    }
    fun extra(c:Context,s:FamilyPlay.Stage):CoursePack? = runCatching {
        file(c,s).openRead().use { CoursePack.parse(CoursePack.bytes(it),s,true) }
    }.getOrNull()
    fun load(c:Context,s:FamilyPlay.Stage):List<FamilyPlay.Card> {
        val base=core(c,s).cards
        return base+extra(c,s)?.cards.orEmpty().filterNot { x -> base.any { it.title==x.title } }
    }
    fun remove(c:Context,s:FamilyPlay.Stage,done:(String)->Unit) {
        if(!busy.compareAndSet(false,true)) return done("请等待当前操作完成")
        disk.execute {
            val ok=runCatching { file(c,s).delete(); extra(c,s)==null }.getOrDefault(false)
            busy.set(false)
            done(if(ok)"已恢复内置课程" else "删除失败")
        }
    }
    fun install(c:Context,s:FamilyPlay.Stage,link:String,done:(String)->Unit) {
        if(!busy.compareAndSet(false,true)) return done("请等待当前操作完成")
        kotlin.concurrent.thread(name="bud-course-fetch") {
            val result=runCatching {
                val hash=link.substringAfterLast('#',"")
                require(hash.matches(Regex("[0-9a-fA-F]{64}")))
                val url=URL(link.substringBefore('#'))
                require(url.protocol=="https" && url.host.isNotEmpty() && url.userInfo==null)
                val conn=url.openConnection() as HttpsURLConnection
                val data=try {
                    conn.connectTimeout=8000
                    conn.readTimeout=10000
                    conn.instanceFollowRedirects=false
                    conn.useCaches=false
                    require(conn.responseCode==200 && conn.contentLength<=CoursePack.MAX_BYTES)
                    conn.inputStream.use { CoursePack.bytes(it) }
                } finally { conn.disconnect() }
                CoursePack.verify(data,hash)
                val pack=CoursePack.parse(data,s,true)
                val base=core(c,s)
                require(pack.cards.none { x -> base.cards.any { it.title==x.title } })
                disk.submit<String> {
                    require(pack.revision>(extra(c,s)?.revision ?: 0))
                    val f=file(c,s)
                    val out=f.startWrite()
                    try { out.write(data);f.finishWrite(out) }
                    catch(e:Exception){f.failWrite(out);throw e}
                    check(extra(c,s)==pack)
                    "已安装 ${pack.cards.size} 个扩展活动"
                }.get()
            }
            busy.set(false)
            done(result.getOrDefault("未安装，请检查地址、校验值、阶段和版本"))
        }
    }
}
