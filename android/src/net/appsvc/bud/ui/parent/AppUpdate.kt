@file:Suppress("DEPRECATION")
package net.appsvc.bud.ui.parent

import android.content.*
import android.content.pm.PackageManager
import android.database.MatrixCursor
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.LinearLayout
import net.appsvc.bud.Home
import org.json.JSONObject
import java.io.*
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import javax.net.ssl.HttpsURLConnection

private const val CDN="https://cdn.appsvc.net/apk/bud-os/"
private const val MIME="application/vnd.android.package-archive"
private const val AUTH="net.appsvc.bud.updates"
private const val MAX=96L*1024*1024
private val filename=Regex("[0-9a-f]{64}\\.apk")
private fun folder(ctx:Context)=File(ctx.cacheDir,"d10-updates")

// A single read-only, explicitly granted URI. Never resolve arbitrary document paths.
class UpdateProvider:ContentProvider() {
    override fun onCreate():Boolean {
        context?.let { AppUpdate.cleanCache(it.applicationContext) }
        return true
    }
    private fun file(uri:Uri):File {
        val key=uri.pathSegments.singleOrNull() ?: throw FileNotFoundException()
        if(uri.authority!=AUTH || !filename.matches(key))throw FileNotFoundException()
        return File(folder(requireNotNull(context)),key)
    }
    override fun getType(uri:Uri)=MIME
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
        if(mode!="r")throw FileNotFoundException()
        return ParcelFileDescriptor.open(file(uri),ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,args:Array<out String>?,sort:String?):MatrixCursor {
        val f=file(uri)
        val columns=listOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE).filter { projection==null || it in projection }
        return MatrixCursor(columns.toTypedArray()).apply {
            val row=newRow()
            columns.forEach { if(it==OpenableColumns.SIZE)row.add(f.length()) else row.add("BudOS.apk") }
        }
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri?=null
    override fun delete(uri:Uri,selection:String?,args:Array<out String>?)=0
    override fun update(uri:Uri,values:ContentValues?,selection:String?,args:Array<out String>?)=0
}

internal class AppUpdate(home:Home,private val panel:ParentPanel,private val deviceId:String):ParentViews(home) {
    private data class BuildInfo(val name:String,val code:Int,val size:Long,val hash:String,val log:String)
    private class Problem(val why:String):IOException()
    private val pm=home.packageManager
    private val local=pm.getPackageInfo(home.packageName,PackageManager.GET_SIGNATURES)
    private val prefs=home.getSharedPreferences("bud",0)
    private val phone=deviceId=="generic"
    private val deviceLabel=if(phone)"手机通用版" else "D10"
    init { require(deviceId=="d10" || phone) }
    private val titles=listOf("正式版","测试版")
    private var channel=if(phone) 0 else prefs.getInt("update.channel",if(local.versionName.orEmpty().contains("-test"))1 else 0).coerceIn(0,1)
    private val key get()=if(channel==1)"test" else "release"
    private val apk get()=if(phone)"r.apk" else if(channel==1)"d_d10.apk" else "r_d10.apk"
    private var offer:BuildInfo?=null
    private var ready:File?=null
    private var busy=false
    private var status="只在点击检查时联网，不会自动安装。"
    @Volatile private var generation=0
    private lateinit var body:LinearLayout
    companion object {
        private val worker=Executors.newSingleThreadExecutor()

        // Run once per app process, serialized with the downloader. A provider
        // restart while Android reads a pending upgrade must keep that file.
        fun cleanCache(app:Context) {
            worker.execute {
                val files=folder(app).listFiles() ?: return@execute
                val pm=app.packageManager
                val installed=pm.getPackageInfo(app.packageName,0).versionCode
                var pending=installed
                var keep:File?=null
                for(file in files) {
                    if(file.name.endsWith(".part")) file.delete()
                    if(!filename.matches(file.name)) continue
                    val pkg=runCatching { pm.getPackageArchiveInfo(file.path,0) }.getOrNull()
                    if(pkg!=null && pkg.packageName==app.packageName && pkg.versionCode>pending) {
                        keep?.delete()
                        keep=file
                        pending=pkg.versionCode
                    } else file.delete()
                }
            }
        }
    }

    fun close(){generation++}
    fun render(v:LinearLayout){body=v;draw()}
    private fun draw():Unit=with(body){
        removeAllViews()
        note("当前版本  ${local.versionName}  ·  $deviceLabel")
        card {
            if(!phone && !busy) choices(titles,channel) { i ->
                if(i!=channel)select(i)
            } else note(titles[channel])
            note(status)
            if(!busy)action("检查更新",offer==null){ checkNow() }
        }
        val info=offer
        if(info!=null)card {
            put(label("${info.name}  ·  ${(info.size*10/1048576)/10.0} MB",bold=true))
            note(info.log)
            if(!busy && info.code>local.versionCode){
                if(ready==null)action("下载更新",true){download(info)}
                else action("安装更新",true){install()}
            }
        }
        if(busy)action("取消"){cancel()}
    }
    private fun select(i:Int){
        channel=i
        prefs.edit().putInt("update.channel",i).apply()
        offer=null;ready=null
        status="已选择${titles[i]}，点击检查更新。切换渠道不会降级。"
        draw()
    }
    private fun cancel(){
        generation++;busy=false;status="已取消";draw()
    }
    private fun post(id:Int,action:()->Unit){
        home.runOnUiThread {
            if(id==generation && panel.isCurrent(ParentPanel.Page.UPDATE))action()
        }
    }
    private fun start(message:String,task:(Int)->Unit){
        if(busy)return
        val id=++generation
        busy=true;status=message;draw()
        worker.execute {
            try{ task(id) }catch(e:Exception){
                post(id){
                    busy=false
                    status=when(e){
                        is Problem -> e.why
                        is org.json.JSONException -> "更新清单无效，请稍后重试。"
                        else -> "更新失败，请检查网络和剩余空间后重试。"
                    }
                    draw()
                }
            }
        }
    }
    private fun get(id:Int,path:String,limit:Long,write:(ByteArray,Int,Long)->Unit){
        val conn=URL(CDN+path).openConnection() as HttpsURLConnection
        try{
            conn.connectTimeout=10000;conn.readTimeout=20000
            conn.instanceFollowRedirects=false;conn.useCaches=false
            conn.setRequestProperty("Cache-Control","no-cache")
            conn.setRequestProperty("Accept-Encoding","identity")
            if(conn.responseCode!=200)throw Problem("服务器返回 ${conn.responseCode}，请稍后重试。")
            conn.inputStream.use { stream ->
                var total=0L
                val buf=ByteArray(32768)
                while(id==generation){
                    val n=stream.read(buf)
                    if(n<0)return
                    total+=n
                    if(total>limit)throw Problem("文件大小不符，请重新检查更新。")
                    write(buf,n,total)
                }
                throw InterruptedIOException()
            }
        }finally{conn.disconnect()}
    }
    private fun checkNow(){
        val tag=key
        val manifest=if(phone)"release.json" else "${tag}_d10.json"
        offer=null;ready=null
        start("正在检查更新…"){id->
            val buf=ByteArrayOutputStream()
            get(id,"$manifest?t=${System.currentTimeMillis()}",65536){bytes,n,_->buf.write(bytes,0,n)}
            val j=JSONObject(buf.toString("UTF-8"))
            if(j.getString("channel")!=tag||j.getString("device")!=deviceId||j.getString("package")!=home.packageName)
                throw Problem("更新渠道或机型不匹配。")
            val info=if(j.getBoolean("available")) BuildInfo(j.getString("versionName"),j.getInt("versionCode"),
                j.getLong("size"),j.getString("sha256"),j.getString("changelog")) else null
            if(info!=null && (info.size !in 1..MAX || !filename.matches(info.hash+".apk") ||
                info.code<1 || info.name.isBlank() || info.log.isBlank()))throw Problem("更新清单不完整。")
            post(id){
                offer=info;busy=false
                status=when{
                    info==null -> "暂无${titles[channel]}，当前版本不受影响。"
                    info.code==local.versionCode -> "当前已是最新版本。"
                    info.code<local.versionCode -> "此渠道的版本较旧，不支持降级。"
                    else -> "发现新版本，请查看更新内容。"
                }
                draw()
            }
        }
    }
    private fun download(info:BuildInfo){
        val path=apk+"?v="+info.hash
        start("准备下载…"){id->
            val dir=folder(home)
            dir.mkdirs()
            dir.listFiles()?.forEach { it.delete() }
            if(dir.usableSpace<info.size*2+10485760L)throw Problem("空间不足，请先清理设备。")
            val temp=File.createTempFile("bud",".part",dir)
            try{
                val digest=MessageDigest.getInstance("SHA-256")
                var percent=-1
                temp.outputStream().buffered().use { out ->
                    get(id,path,info.size){bytes,n,total->
                        out.write(bytes,0,n);digest.update(bytes,0,n)
                        val p=(total*100/info.size).toInt()
                        if(p>=percent+5 || p==100){
                            percent=p
                            post(id){status=if(p==100)"正在校验安装包…" else "正在下载 $p%";draw()}
                        }
                    }
                }
                val hash=digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
                if(temp.length()!=info.size || hash!=info.hash)throw Problem("文件校验失败，请重新检查更新。")
                val file=File(dir,hash+".apk")
                if(!temp.renameTo(file))throw IOException()
                try {
                    val pkg=pm.getPackageArchiveInfo(file.path,PackageManager.GET_SIGNATURES)
                    val sig=local.signatures.orEmpty()
                    if(pkg==null || pkg.packageName!=home.packageName || pkg.versionCode!=info.code ||
                        pkg.versionCode<=local.versionCode || pkg.versionName!=info.name ||
                        sig.isEmpty() || !sig.contentEquals(pkg.signatures.orEmpty()))
                        throw Problem("安装包版本或签名不匹配，已停止。")
                    ZipFile(file).use { zip ->
                        val profile=zip.getInputStream(zip.getEntry("assets/device.json")).bufferedReader().use { it.readText() }
                        if(JSONObject(profile).getString("id")!=deviceId)throw Problem("安装包不适用于当前设备。")
                    }
                    if(id!=generation)throw InterruptedIOException()
                    post(id){ready=file;busy=false;status="校验通过，请点击安装。";draw()}
                } catch(e:Exception){file.delete();throw e}
            }finally{temp.delete()}
        }
    }
    private fun install(){
        val file=ready ?: return
        if(!file.isFile){ready=null;status="安装包已清理，请重新下载。";draw();return}
        if(Build.VERSION.SDK_INT>=26 && !pm.canRequestPackageInstalls()){
            val settings=Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+home.packageName))
            status=if(panel.systemRequest(74){home.startActivityForResult(settings,74)})
                "允许芽芽安装应用后，再点安装更新。" else "请在系统设置中允许芽芽安装未知应用。"
        }else{
            val intent=Intent(Intent.ACTION_INSTALL_PACKAGE,Uri.parse("content://$AUTH/${file.name}"))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT,true)
            status=if(panel.systemRequest(75){home.startActivityForResult(intent,75)})
                "请在系统安装器确认。如已取消，可再次安装。" else "未能打开系统安装器。"
        }
        draw()
    }
}
