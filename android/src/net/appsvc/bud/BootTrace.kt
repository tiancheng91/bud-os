package net.appsvc.bud

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.*
import android.view.*
import android.widget.*
import java.io.File
import java.util.concurrent.atomic.AtomicLong

internal object BootTrace {
    private var file:File?=null
    @Volatile private var start=0L
    private val seen=HashSet<String>()
    private val lastBeat=AtomicLong()
    private var installed=false
    private val rows=ArrayList<String>()
    @Synchronized fun begin(ctx:Context) {
        val f=File(ctx.filesDir,"bud-start.log")
        runCatching {
            if(f.exists() && f.length()>0) f.renameTo(File(ctx.filesDir,"bud-last.log"))
            f.writeText("")
        }
        file=f
        start=SystemClock.elapsedRealtime()
        rows.clear()
        seen.clear()
        mark("01  Home 进入  API "+Build.VERSION.SDK_INT+" "+Build.SUPPORTED_ABIS.firstOrNull())
        lastBeat.set(start)
        if(!installed) {
            installed=true
            val old=Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { t,e ->
                runCatching { failure("异常",e) }
                old?.uncaughtException(t,e)
            }
            val main=Looper.getMainLooper()
            val handler=Handler(main)
            Thread({
                var stuck=false
                while(SystemClock.elapsedRealtime()-start<180000L) {
                    val posted=SystemClock.elapsedRealtime()
                    handler.post { lastBeat.set(SystemClock.elapsedRealtime()) }
                    Thread.sleep(1500)
                    val lag=SystemClock.elapsedRealtime()-lastBeat.get()
                    if(lag>3000 && !stuck) {
                        stuck=true
                        mark("!! 主线程超过 3 秒未响应")
                        frames(main.thread.stackTrace)
                    } else if(stuck && lastBeat.get()>=posted) {
                        mark("主线程已恢复")
                        stuck=false
                    }
                }
            },"bud-start-watch").apply { isDaemon=true; start() }
        }
    }
    private fun frames(stack:Array<StackTraceElement>) {
        (stack.take(4)+stack.filter { it.className.startsWith("net.appsvc.bud.") }.take(4))
            .distinct().forEach { mark("  "+it.className.substringAfterLast('.')+"."+it.methodName+":"+it.lineNumber) }
    }
    fun failure(label:String,e:Throwable) {
        val cause=e.cause ?: e
        mark(label+" "+cause.javaClass.simpleName)
        frames(cause.stackTrace)
    }
    @Synchronized fun mark(msg:String) {
        val f=file ?: return
        if(rows.size>=140 || !seen.add(msg))return
        val line=(SystemClock.elapsedRealtime()-start).toString()+"  "+msg
        rows.add(line)
        runCatching { f.appendText(line+"\n") }
    }
    @Synchronized fun tail(n:Int)=rows.takeLast(n).joinToString("\n")
}

// Separate process and task: even a wedged Home looper cannot block this viewer.
class BootReport: Activity() {
    private val h=Handler(Looper.getMainLooper())
    private lateinit var log:TextView
    private lateinit var scroll:ScrollView
    private var previous=false
    private val refresh=object:Runnable {
        override fun run(){
            val f=File(filesDir,if(previous)"bud-last.log" else "bud-start.log")
            val body=runCatching{ f.readText() }.getOrNull().orEmpty().ifBlank {
                if(previous)"暂无上次记录" else "暂无记录，请先点启动芽芽。"
            }
            if(body!=log.text.toString()){
                log.text=body
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
            h.postDelayed(this,700)
        }
    }
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        val box=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(12,12,12,12)
        }
        box.addView(TextView(this).apply{
            text="D10 启动诊断   ·   1.1.5   /   毫秒"
            textSize=17f
            setTextColor(Color.rgb(12,67,93))
        })
        val buttons=LinearLayout(this)
        fun button(name:String,action:()->Unit){
            buttons.addView(Button(this).apply{
                text=name
                textSize=13f
                setPadding(2,0,2,0)
                setOnClickListener { action() }
            },LinearLayout.LayoutParams(0,-2,1f))
        }
        button("本次"){ previous=false; update() }
        button("上次"){ previous=true; update() }
        button("启动芽芽"){
            startActivity(Intent(this,Home::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        box.addView(buttons)
        log=TextView(this).apply{
            setTextColor(Color.BLACK)
            textSize=14f
            setTextIsSelectable(true)
        }
        scroll=ScrollView(this).apply{addView(log)}
        box.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(box)
    }
    private fun update(){ h.removeCallbacks(refresh); h.post(refresh) }
    override fun onResume(){super.onResume(); update()}
    override fun onPause(){h.removeCallbacks(refresh);super.onPause()}
}
