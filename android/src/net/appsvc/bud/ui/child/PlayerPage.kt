package net.appsvc.bud.ui.child

import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.ui.Viewport

import android.content.res.ColorStateList
import android.graphics.Outline
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.*
import android.view.ViewOutlineProvider
import android.widget.*

/** Timeline and mascot schedule their own updates, independent of cover layout. */
internal class PlayerPage(home:Home,s:Session,v:Viewport):ChildViews(home,s,v) {
    private val song = s.selected
    private val yellow = "#ffda83"
    private val lilac = "#d4d2ee"
    private val elapsed = label(time(s.position),13,lilac,false)
    private val seek=SeekBar(home)
    private val level = label(session.volumeLabel,12,lilac,false)
    fun volumeChanged(){level.text=session.volumeLabel}
    private var dragging=false
    private val update=object:Runnable{
        override fun run(){
            if(!seek.isAttachedToWindow || !session.playing)return
            if(!dragging){
                val ms=session.position
                elapsed.text=time(ms)
                seek.progress=ms
            }
            seek.postDelayed(this,1000)
        }
    }
    fun stop() { seek.removeCallbacks(update) }
    fun build(animateCover:Boolean,animateHeart:Boolean):View = line().apply {
        background=wash("#353566","#1b1c39")
        val saved=song?.favorite==true
        val heart=circle(if(saved)R.drawable.u_liked else R.drawable.u_heart,
            if(saved)"取消收藏" else "收藏",if(saved)"#ff998b" else night,null,touch){session.toggleFavorite()}
        if(animateHeart)heart.pop()
        val title=if(session.playing)"正在播放" else "已暂停"
        put(header(title,home::back,heart,night,wakeStatus(dark=true)),MATCH_PARENT,viewport.header)
        val area=viewport.height-viewport.header
        val side=when{
            wide -> minOf((viewport.width*.33f).toInt(),(area*.74f).toInt())
            else -> minOf((viewport.width*.70f).toInt(),(area*.41f).toInt())
        }
        val art=FrameLayout(home).apply{
            layer(cover(song).apply{
                if(song?.category==0)setImageResource(R.drawable.art_moon)
                outlineProvider=object:ViewOutlineProvider(){
                    override fun getOutline(view:View,outline:Outline) {outline.setOval(0,0,view.width,view.height)}
                }
                clipToOutline=true
                if(animateCover && motion){ alpha=.5f;animate().alpha(1f).setDuration(160).start() }
            },side,side)
            layer(BudView(home,motion).apply {
                if(session.playing)display(BudMotion.Mood.MUSIC)
                if (session.tapToTalkAvailable) {
                    tap("点芽芽说话") { session.beginChat() }
                    foreground = null
                }
            },side/3,side/3,Gravity.BOTTOM or Gravity.END)
        }
        fill(line(wide).apply{
            if(wide)fill(art,.86f) else {
                val sz=side+dp(if(small)8 else 25)
                put(art,sz,sz)
            }
            fill(controls(area,side))
        })
    }

    private fun controls(area:Int,side:Int)=line().apply{
        pad(gap,0)
        val available=if(wide)area else area-side-dp(if(small)8 else 25)
        val tight=available<dp(260)
        fill(line().apply{
            put(label(song?.title?:"暂无音频",if(tight)18 else 25,night))
            val subtitle=session.status.ifBlank{song?.let{
                listOf(it.album, it.artist, categories[it.category]).filter(String::isNotBlank).joinToString(" · ")
            }.orEmpty()}
            if(available>dp(168))put(label(subtitle,if(tight)12 else 15,lilac,false))
        })
        put(seek.apply{
            contentDescription="播放进度"
            max=session.duration.coerceAtLeast(1)
            isEnabled=session.duration>0
            progress=session.position
            progressTintList=ColorStateList.valueOf(color(yellow))
            thumbTintList=progressTintList
            progressBackgroundTintList=ColorStateList.valueOf(color("#69658d"))
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar:SeekBar){dragging=true}
                override fun onProgressChanged(bar:SeekBar,value:Int,user:Boolean){
                    if(user) {
                        elapsed.text=time(value)
                        if(!dragging)session.seek(value)
                    }
                }
                override fun onStopTrackingTouch(bar:SeekBar){
                    dragging=false
                    if(session.selected?.uri==song?.uri)session.seek(bar.progress)
                }
            })
            if(session.playing)postDelayed(update,1000)
        },MATCH_PARENT,if(tight)dp(30) else touch)
        put(line(true).apply{
            pad(dp(14),0)
            put(elapsed,WRAP_CONTENT)
            // Reserve both timestamps first, including tracks longer than 99 minutes.
            val duration = time(session.duration)
            val stamps = elapsed.paint.measureText(duration)*2 + dp(12)
            val areaWidth = if(wide) viewport.width/1.86f else viewport.width.toFloat()
            if (stamps + level.paint.measureText("音量 100%") < areaWidth-2*gap-dp(28)) {
                fill(level)
            } else space()
            put(label(duration,13,lilac,false),WRAP_CONTENT)
        })
        val big=minOf(dp(if(tight)60 else 80),(available*.32f).toInt())
        val key=minOf(touch,((if(wide)viewport.width*.53f else viewport.width.toFloat()).toInt()-2*gap-big)/4)
        put(line(true).apply{
            fun control(id:Int,title:String,tint:String=night,act:()->Unit){
                fill(FrameLayout(home).apply{layer(circle(id,title,tint,null,key,act),key,key)})
            }
            control(if(session.repeatOne)R.drawable.u_one else R.drawable.u_repeat,
                if(session.repeatOne)"关闭单曲循环" else "单曲循环",if(session.repeatOne)yellow else night){session.toggleRepeat()}
            control(R.drawable.u_prev,"上一首"){session.skip(-1)}
            put(circle(if(session.playing)R.drawable.u_pause else R.drawable.u_play,
                if(session.playing)"暂停" else "播放","#242345",yellow,big){session.toggle()},big,big)
            control(R.drawable.u_next,"下一首"){session.skip(1)}
            control(R.drawable.u_list,"播放列表"){home.library(5)}
        },MATCH_PARENT,big+dp(if(tight)6 else 22))
        put(chip(R.drawable.u_moon,"暗屏听",lilac,action=home::dim),MATCH_PARENT,
            minOf(touch,(available*.2f).toInt()))
        if(!tight)space(dp(14))
    }
}
