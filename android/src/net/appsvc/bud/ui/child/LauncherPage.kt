package net.appsvc.bud.ui.child

import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.ui.Viewport

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.util.TypedValue
import android.view.*
import android.view.ViewGroup.LayoutParams.*
import android.widget.*

/** Both entry modes share the same queue, illustration and parent gate. */
internal class LauncherPage(home: Home, s: Session, viewport: Viewport):ChildViews(home,s,viewport) {
    private val baby = s.prefs.getBoolean("baby",true)
    private val song = s.selected
    private val primary = if(s.canPauseTrack) R.drawable.u_pause else R.drawable.u_play
    private val heroHeight = viewport.heroHeight
    private val lowerHeight = if(wide) viewport.height-viewport.header else viewport.height-heroHeight

    private lateinit var lockButton: FrameLayout
    private val collapse = Runnable { showLock(false) }
    private lateinit var lockLabel: TextView
    private var expandAnimation: ValueAnimator? = null
    private var expanded = false

    private fun showLock(open: Boolean) {
        expanded = open
        lockButton.removeCallbacks(collapse)
        expandAnimation?.cancel()
        val width = (lockLabel.paint.measureText(lockLabel.text.toString()) + dp(12)).toInt()
        val target = if(open) width else 0
        fun resize(px: Int) {
            lockLabel.layoutParams = lockLabel.layoutParams.apply { this.width=px }
            lockLabel.alpha = px.toFloat()/width
        }
        if(motion && lockButton.isAttachedToWindow){
            expandAnimation=ValueAnimator.ofInt(lockLabel.layoutParams.width,target).apply {
                duration=150
                addUpdateListener { resize(it.animatedValue as Int) }
                start()
            }
        } else resize(target)
        lockButton.contentDescription = if(open) "进入家长中心" else "展开家长入口"
        if(open) lockButton.postDelayed(collapse, 3500)
    }

    fun build():FrameLayout = object : FrameLayout(home) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (expanded && event.actionMasked == MotionEvent.ACTION_DOWN) {
                val bounds = android.graphics.Rect()
                lockButton.getGlobalVisibleRect(bounds)
                if (!bounds.contains(event.rawX.toInt(),event.rawY.toInt())) showLock(false)
            }
            return super.dispatchTouchEvent(event)
        }
        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (!hasWindowFocus && expanded) showLock(false)
        }
        override fun onDetachedFromWindow() {
            lockButton.removeCallbacks(collapse)
            expandAnimation?.cancel()
            super.onDetachedFromWindow()
        }
    }.apply {
        setBackgroundColor(color(cream))
        layer(line(wide).apply {
            put(scene(),viewport.heroWidth,heroHeight)
            fill(if(!session.access.local) onlineOrLearning() else if(baby) simple() else choose())
        })
        layer(statusBar(),MATCH_PARENT,viewport.header,Gravity.TOP)
    }

    private fun statusBar() = line(true).apply {
        pad(gap,0)
        fun status(res:Int,title:String) {
            space(dp(7))
            val side=dp(if(small)17 else 20)
            put(icon(res,ink).apply{contentDescription=title},side,side)
        }
        if (session.device.immersive) {
            put(TextClock(home).apply{
                format12Hour="HH:mm";format24Hour="HH:mm"
                setTextColor(color(ink))
                setTextSize(TypedValue.COMPLEX_UNIT_PX,dp(if(small)15 else 18).toFloat())
                paint.isFakeBoldText=true
                gravity=Gravity.CENTER
            },WRAP_CONTENT,MATCH_PARENT)
            val online=home.getSystemService(ConnectivityManager::class.java).activeNetwork!=null
            val cap=home.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            status(if(online)R.drawable.u_wifi else R.drawable.u_offline, if(online)"已联网" else "离线")
            if(cap in 0..100){
                space(dp(6))
                put(label("$cap%",if(small)13 else 15),WRAP_CONTENT,MATCH_PARENT)
            }
        } else {
            put(icon(R.drawable.art_bud,null),dp(32),dp(32))
            space(dp(4))
            put(label("芽芽",if(small)15 else 17),WRAP_CONTENT,MATCH_PARENT)
        }
        space()
        lockButton=FrameLayout(home).apply {
            val size=dp(if(small)34 else 39)
            val surface = line(true).apply {
                background=box("#edfffdf5",50)
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                lockLabel=label(if(small)"家长" else "家长中心",if(small)13 else 14).apply {
                    pad(dp(10),0)
                    gravity=Gravity.CENTER_VERTICAL or Gravity.END
                    ellipsize=null
                    alpha=0f
                }
                put(lockLabel,0,MATCH_PARENT)
                put(icon(R.drawable.u_lock,ink).apply { pad(dp(if(small)8 else 9)) },size,size)
            }
            layer(surface,WRAP_CONTENT,size,Gravity.END or Gravity.CENTER_VERTICAL)
            minimumWidth=touch
            isFocusable=true
            contentDescription="展开家长入口"
            // One surface, no second background or ripple around the larger hit area.
            setOnClickListener { if(expanded){showLock(false);home.parents()} else showLock(true) }
        }
        put(lockButton,WRAP_CONTENT,MATCH_PARENT)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun scene() = FrameLayout(home).apply {
        background=wash("#9adff9","#eafad7")
        layer(icon(R.drawable.art_field).apply{scaleType=ImageView.ScaleType.FIT_XY})
        val head=viewport.header
        val pill=dp(if(small)29 else 40)
        val available=(heroHeight-head-pill).coerceAtLeast(1)
        val mascot=BudView(home,motion,livelyHome = true).apply {
            display(when {
                session.asleep -> BudMotion.Mood.DROWSY
                session.playing -> BudMotion.Mood.MUSIC
                else -> BudMotion.Mood.IDLE
            })
        }
        layer(mascot,MATCH_PARENT,(available*.89f).toInt(),Gravity.TOP,head)
        for(right in listOf(false,true)){
            val side=dp(if(small)21 else 28)
            val note=icon(if(right)R.drawable.u_note else R.drawable.u_music,if(right)"#ed8950" else "#228578")
            note.rotation=if(right)18f else -16f
            val x=(viewport.heroWidth*(if(right).87f else .13f)).toInt()
            addView(note,FrameLayout.LayoutParams(side,side).apply{
                leftMargin=x-side/2;topMargin=(heroHeight*(if(right).40f else .47f)).toInt()
            })
        }
        val status=wakeStatus().apply {
            background=box("#edfffdf5",50)
            pad(dp(if(small)9 else 14),0)
        }
        layer(status,WRAP_CONTENT,pill,Gravity.TOP or Gravity.CENTER_HORIZONTAL,head+available-dp(3))
        fun speak(){ if(baby)mascot.greet() else home.openChat() }
        tap(if(baby)"芽芽，长按三秒打开家长中心" else "和芽芽聊聊，长按三秒打开家长中心",::speak)
        foreground=null
        val settings=Runnable{if(isPressed && isAttachedToWindow){isPressed=false;home.parents()}}
        setOnTouchListener { v,e ->
            when(e.actionMasked){
                MotionEvent.ACTION_DOWN->{v.isPressed=true;v.postDelayed(settings,3000)}
                MotionEvent.ACTION_UP->{
                    v.removeCallbacks(settings)
                    if(v.isPressed)v.performClick()
                    v.isPressed=false
                }
                MotionEvent.ACTION_MOVE->if(e.x<0||e.x>v.width||e.y<0||e.y>v.height){v.isPressed=false;v.removeCallbacks(settings)}
                MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN->{v.isPressed=false;v.removeCallbacks(settings)}
            }
            true
        }
    }
    private fun description():String = when {
        session.asleep->"已休眠"
        session.status.isNotBlank()->session.status
        song==null->"请家人先添加本地音频"
        session.loadingTrack->"正在加载"
        session.playing->"正在播放 · "+song.album.ifBlank{categories[song.category]}
        session.position>0->"上次听到 "+time(session.position)
        else->song.album.ifBlank{categories[song.category]}
    }
    private fun lower() = line().apply {
        setPadding(gap,if(wide)viewport.header else dp(4),gap,dp(if(small)6 else 14))
    }
    private fun primaryAction() {
        if(song==null)home.parents() else {
            val paused = session.canPauseTrack
            session.toggle()
            if(!paused && !session.asleep)home.player()
        }
    }
    private fun onlineOrLearning() = lower().apply {
        fill(label("你好，我是芽芽",if(small) 19 else 26))
        if (session.access.cloud) {
            put(chip(R.drawable.u_book,"云故事","#534180","#e8e3fa"){home.library(2)},MATCH_PARENT,touch)
            space(dp(10))
        }
        if (session.canLearn) put(chip(R.drawable.u_sparkles,"陪我学",ink,"#ffe199"){home.learning()},MATCH_PARENT,touch)
        space(dp(10))
    }
    private fun simple() = lower().apply {
        fill(line().apply {
            put(label(song?.title?:"你好，我是芽芽",if(small)20 else 27))
            space(dp(4))
            put(label(description(),if(small)13 else 16,muted,false))
            tap(if(song==null)"添加本地音频" else "打开播放器"){
                if(song==null)home.parents() else home.player()
            }
        },1.25f)
        val title=when{song==null->"家长添加";session.canPauseTrack->"暂停";else->"继续听"}
        val play=chip(if(song==null)R.drawable.u_lock else primary,title,cream,ink,
            if(small)18 else 21,"#ffdc73",::primaryAction)
        put(play,dp(if(small)174 else 210),minOf(dp(72),maxOf(touch,(lowerHeight*.26f).toInt())))
        fill(line(true).apply {
            if (session.firstShelf != null) fill(chip(R.drawable.u_library,"选内容"){home.library(0)})
            if (session.access.kids) {
                put(View(home).apply{setBackgroundColor(color("#cad4c9"))},dp(1),dp(17))
                fill(chip(R.drawable.u_sparkles,"推荐歌单",accent="#c9801a"){home.library(LibraryPage.RECOMMENDED)})
            } else if (session.canLearn) fill(chip(R.drawable.u_sparkles,"陪我学"){home.learning()})
            else if(session.firstShelf==null) fill(label("请家长开启内容",15,muted))
        })
    }
    private fun choose() = lower().apply {
        val colors=listOf("#ffdf84","#a8e7d1","#dfd1ff")
        val inks=listOf("#72400f","#145949","#533985")
        fill(line(true).apply{
            for(i in categories.indices){
                if(!session.shelf(i))continue
                if(childCount>0)space(dp(if(small)7 else 11))
                fill(line().apply {
                    background=box(colors[i],if(small)16 else 22)
                    pad(dp(5),dp(7))
                    fill(icon(covers[i]))
                    val title = if(i==2) session.access.storyTitle else categories[i]
                    put(label(title,if(small)15 else 19,inks[i]))
                    tap(title){home.library(i)}
                })
            }
            if (childCount==0) {
                if(session.canLearn) fill(chip(R.drawable.u_sparkles,"陪我学"){home.learning()})
                else fill(label("请家长开启内容",15,muted))
            }
        },1.55f)
        if(viewport.showShortcuts) {
            fill(line(true).apply {
                if (session.access.kids) {
                    fill(chip(R.drawable.u_sparkles,"推荐歌单",accent="#c9801a"){home.library(LibraryPage.RECOMMENDED)})
                    put(View(home).apply{setBackgroundColor(color("#d4d9ca"))},dp(1),dp(19))
                }
                if (session.access.local)
                    fill(chip(R.drawable.u_liked,"收藏",accent="#ed735f"){home.library(3)})
            },.95f)
        } else space(dp(9))
        fill(miniPlayer(),1.03f)
    }
    private fun miniPlayer() = line(true).apply {
        background=box("#123f39",if(small)16 else 24)
        pad(dp(if(small)7 else 12),dp(5))
        val side=maxOf(dp(38),minOf(dp(58),(lowerHeight*.175f).toInt()))
        fill(line(true).apply{
            put(cover(song),side,side)
            space(dp(8))
            fill(line().apply{
                put(label(song?.title?:"添加本地音频",if(small)14 else 18,cream).apply{gravity=Gravity.START})
                put(label(description(),if(small)12 else 14,"#c5dfd6",false).apply{gravity=Gravity.START})
            })
            tap(if(song==null)"家长添加" else "打开播放器"){ if(song==null)home.parents() else home.player() }
        })
        put(circle(primary,"播放或暂停",ink,"#ffdc73",touch){
            if(song==null)home.parents() else session.toggle()
        },touch,touch)
        put(circle(R.drawable.u_next,"下一首",cream,null,touch){session.skip(1)},touch,touch)
    }
}
