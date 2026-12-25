package net.appsvc.bud.ui.child

import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.ui.Viewport
import net.appsvc.bud.catalog.Song

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.*
import android.widget.*

internal val categories = listOf("儿歌", "音乐", "故事")
internal val covers = listOf(R.drawable.art_chick, R.drawable.art_radio, R.drawable.art_book)
internal fun time(ms:Int) = java.lang.String.format(java.util.Locale.ROOT,"%02d:%02d",ms/60000,ms/1000%60)

internal open class ChildViews(val home:Home, val session:Session, val viewport:Viewport) {
    val ink = "#16483f"
    val cream = "#fff9eb"
    val muted = "#537069"
    val night = "#fff1d2"
    val small = viewport.compact
    val wide = viewport.wide
    val gap = viewport.margin
    val touch = viewport.touch
    val motion = !session.prefs.getBoolean("reduceMotion",false) &&
        session.prefs.getString("powerMode","normal") != "eco" && home.allowsMotion()
    fun dp(n:Int) = viewport.dp(n)
    fun color(value:String) = Color.parseColor(value)
    fun box(value:String, r:Int=22) = GradientDrawable().apply {
        setColor(color(value))
        cornerRadius=dp(r).toFloat()
    }
    fun wash(top:String,bottom:String) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(color(top),color(bottom)))
    fun line(row:Boolean=false) = LinearLayout(home).apply {
        orientation=if(row) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity=Gravity.CENTER
    }
    fun LinearLayout.put(v:View,w:Int=MATCH_PARENT,h:Int=WRAP_CONTENT,weight:Float=0f){
        addView(v,LinearLayout.LayoutParams(w,h,weight))
    }
    fun LinearLayout.fill(v:View,share:Float=1f) {
        if(orientation==LinearLayout.HORIZONTAL) put(v,0,MATCH_PARENT,share)
        else put(v,MATCH_PARENT,0,share)
    }
    fun LinearLayout.space(px:Int=0){
        if(px>0)put(Space(home),px,px) else fill(Space(home))
    }
    fun FrameLayout.layer(v:View,w:Int=MATCH_PARENT,h:Int=MATCH_PARENT,gravity:Int=Gravity.CENTER,top:Int=0){
        addView(v,FrameLayout.LayoutParams(w,h,gravity).apply{topMargin=top})
    }
    fun View.pad(x:Int,y:Int=x) = setPadding(x,y,x,y)
    fun <T: View> T.tap(label:String, action:()->Unit):T {
        contentDescription=label
        isFocusable=true
        if(motion) foreground=RippleDrawable(ColorStateList.valueOf(0x30217f70),null,box("#ffffff"))
        setOnClickListener { action() }
        return this
    }
    fun View.pop() {
        if(!motion) return
        scaleX=.87f;scaleY=.87f
        animate().scaleX(1f).scaleY(1f).setDuration(180).start()
    }
    fun label(value:String,size:Int=16,tint:String=ink,bold:Boolean=true,lines:Int=1) = TextView(home).apply{
        text=value
        val fontScale=resources.configuration.fontScale.coerceIn(.9f,1.24f)
        setTextSize(TypedValue.COMPLEX_UNIT_PX,size*viewport.unit*fontScale)
        setTextColor(color(tint))
        paint.isFakeBoldText=bold
        includeFontPadding=false
        gravity=Gravity.CENTER
        maxLines=lines
        ellipsize=TextUtils.TruncateAt.END
    }
    fun icon(res:Int,tint:String?=null) = ImageView(home).apply{
        setImageResource(res)
        if(tint!=null)setColorFilter(color(tint))
        scaleType=ImageView.ScaleType.FIT_CENTER
    }
    fun circle(res:Int,name:String,fg:String,bg:String?,side:Int,action:()->Unit) =
        icon(res,fg).apply{
            if(bg!=null)background=box(bg,100)
            pad(side/4)
            tap(name,action)
        }
    fun chip(id:Int,title:String,fg:String=ink,bg:String?=null,size:Int=if(small)14 else 16,
             accent:String=fg,action:()->Unit) = line(true).apply{
        if(bg!=null)background=box(bg,64)
        put(icon(id,accent),dp(size+5),dp(size+5))
        space(dp(5))
        put(label(title,size,fg),WRAP_CONTENT,MATCH_PARENT)
        tap(title,action)
    }
    fun wakeStatus(dark:Boolean=false) = line(true).apply {
        val mutedTimer=session.sleepRemainingMinutes>0 && session.prefs.getBoolean("timerMuteMic",false)
        val hint=when{
            session.asleep -> "已休眠 · 麦克风已关"
            mutedTimer -> "定时中 · 麦克风已关闭"
            session.micStarting -> "麦克风准备中"
            !session.listening -> if(session.prefs.getBoolean("mic",false)) "麦克风不可用" else "麦克风已关闭"
            session.wakeSuppressed && session.tapToTalkAvailable -> "点芽芽说话"
            session.wakeSuppressed -> "播放中 · 按键唤醒"
            session.tapToTalkAvailable -> if (small && dark) "说你好芽芽" else "说你好芽芽 · 或点芽芽"
            else -> if(dark)"说你好芽芽" else "待唤醒 · 说你好芽芽"
        }
        val ready=session.listening && !session.wakeSuppressed && !session.asleep && !mutedTimer
        gravity=Gravity.CENTER
        val tint=if(dark)"#d4d2ee" else if(ready)ink else muted
        if(ready){
            put(ListeningWave(home,motion,standby=true,dark=dark){0f}.apply{visibility=View.VISIBLE},
                dp(if(small)27 else 34),MATCH_PARENT)
        }else{
            val glyph=when {
                session.asleep || mutedTimer -> R.drawable.u_moon
                session.wakeSuppressed -> R.drawable.u_headphones
                else -> R.drawable.u_mic
            }
            put(icon(glyph,tint),dp(if(dark)13 else 17),dp(if(dark)13 else 17))
        }
        space(dp(4))
        put(label(hint,if(dark)12 else if(small)12 else 15,tint,!dark),WRAP_CONTENT,MATCH_PARENT)
    }
    fun header(title:String,back:()->Unit,extra:View?=null,fg:String=ink,subtitle:View?=null) = line(true).apply {
        pad(gap/2,0)
        put(circle(R.drawable.u_left,"返回",fg,null,touch,back),touch,touch)
        if(subtitle==null)fill(label(title,if(small)16 else 18,fg))
        else fill(line().apply{
            gravity=Gravity.CENTER
            put(label(title,if(small)14 else 16,fg))
            put(subtitle,MATCH_PARENT,dp(if(small)18 else 22))
            if (session.tapToTalkAvailable) tap("点这里说话") { session.beginChat() }
        })
        put(extra?:Space(home),touch,touch)
    }
    fun cover(song:Song?) = icon(when {
        song==null -> R.drawable.art_bud
        song.category==0 && (song.title.contains("星") || song.scene.contains("睡")) -> R.drawable.art_moon
        else -> covers[song.category]
    }).apply{
        background=box(listOf("#ffdf84","#a8e7d1","#dfd1ff")[song?.category?:0],12)
        clipToOutline=true
    }
}
