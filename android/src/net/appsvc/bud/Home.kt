@file:Suppress("DEPRECATION","OVERRIDE_DEPRECATION")
package net.appsvc.bud

import net.appsvc.bud.device.DeviceProfile
import net.appsvc.bud.access.AccessSchedule
import net.appsvc.bud.ui.QuietInput
import net.appsvc.bud.ui.child.QuietOrb
import net.appsvc.bud.ui.child.SleepPage
import net.appsvc.bud.catalog.Song
import net.appsvc.bud.ui.child.BudView
import net.appsvc.bud.power.BudAdmin
import net.appsvc.bud.ui.child.ConversationPage
import net.appsvc.bud.ui.child.LauncherPage
import net.appsvc.bud.ui.child.LibraryPage
import net.appsvc.bud.ui.child.LearningPage
import net.appsvc.bud.ui.child.PlayerPage
import net.appsvc.bud.ui.Viewport
import net.appsvc.bud.ui.parent.ParentPanel

import android.Manifest
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.*
import android.view.*
import android.widget.*

/** Navigation lives here. The bound Session owns media, mic and idle deadlines. */
class Home : Activity(), ServiceConnection {
    private enum class Page { HOME, PLAYER, LIBRARY, LEARNING }
    private lateinit var root:FrameLayout
    private val h=Handler(Looper.getMainLooper())
    private var service:Session?=null
    private val fullScreen by lazy { DeviceProfile(assets).immersive }
    internal val usableWidth get() = root.width
    internal val usableHeight get() = root.height
    private var visible=false
    private var page=Page.HOME
    private var category=0
    private var previousList:Int?=null
    private var fromQueue=false
    private var panel:ParentPanel?=null
    private var catalog:LibraryPage?=null
    private var playback:PlayerPage?=null
    private var dialogPage:ConversationPage?=null
    private var lastSong:Song?=null
    private var lastPlayingUri:String?=null
    private var nextSway=0L
    private var nextGreeting=0L
    private var dimmed=false
    private lateinit var surface: FrameLayout
    private var revealed=true
    private var inlineVoice=false
    private var blackBars=true
    private val input by lazy {
        val config=ViewConfiguration.get(this)
        QuietInput(config.scaledTouchSlop.toFloat(),config.scaledDoubleTapSlop.toFloat())
    }
    private val singleTalk=Runnable {
        val s=service ?: return@Runnable
        if(visible && hasWindowFocus() && panel==null && !s.restricted && !s.asleep && !dimmed && !revealed &&
            s.prefs.getBoolean("quietScreen",true) && (s.chat.isNotEmpty() || s.listening && s.prefs.getBoolean("onlineVoice",false))) {
            s.beginChat()
        }
    }
    private fun cancelInput() {
        h.removeCallbacks(singleTalk)
        input.reset()
    }
    private fun hideDesktop() {
        cancelInput()
        revealed=false
    }
    private fun revealDesktop() {
        val s=service ?: return
        if(!visible || panel!=null || s.restricted || s.asleep)return
        cancelInput()
        inlineVoice=s.chat.isNotEmpty() && s.learning==null && !s.cloudStory && !s.interruptedContent
        revealed=true
        clearDim()
        s.touch()
        scheduleDim()
        draw()
    }
    private fun barsOnBlack(black:Boolean) {
        if(blackBars==black)return
        blackBars=black
        val color=if(black) Color.BLACK else Color.parseColor("#fff9eb")
        root.setBackgroundColor(color)
        surface.setBackgroundColor(color)
        systemBars()
    }
    private var lastScreen=""
    private val mascot get()=root.findViewWithTag<BudView>(BudView.TAG)
    private val doze=Runnable {
        if(visible && revealed && !dimmed && panel==null && !root.keepScreenOn)mascot?.doze(true)
    }
    private val quietTimer = QuietTimer()
    private val finishQuiet = Runnable { draw() }

    private fun brightness(value: Float) {
        val attrs = window.attributes
        if (attrs.screenBrightness == value) return
        attrs.screenBrightness = value
        window.attributes = attrs
    }

    private fun timedScreen(requested: String, voice: Boolean): String {
        val now = SystemClock.uptimeMillis()
        val previous = quietTimer.deadline
        val mode = quietTimer.screen(requested, voice, now)
        val deadline = quietTimer.deadline
        if (previous != deadline) {
            h.removeCallbacks(finishQuiet)
            if (deadline > now) h.postAtTime(finishQuiet, deadline)
        }
        when {
            mode == "dark" && requested == "quiet" -> brightness(0f)
            mode == "dark" -> brightness(.06f)
            mode == "quiet" && (!dimmed || !voice || service?.prefs?.getBoolean("wakeLights",true)==true) -> brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
            mode == "quiet" -> brightness(.06f)
            lastScreen == "quiet" || lastScreen == "dark" -> brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
        return mode
    }

    private val darken=Runnable { if(visible && panel==null)dim() }

    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        page=Page.entries.getOrElse(state?.getInt("page")?:0){Page.HOME}
        category=state?.getInt("category")?:0
        fromQueue=category==5
        root=FrameLayout(this).apply{setBackgroundColor(Color.BLACK)}
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(root, FrameLayout.LayoutParams(-1,-1))
        }
        surface=frame
        // Measure every child, including the PIN keypad, in the safe rectangle.
        // Older Android versions already inset a non-fullscreen decor.
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            frame.setOnApplyWindowInsetsListener { v, insets ->
                val types = WindowInsets.Type.displayCutout() or WindowInsets.Type.ime() or
                    (if (fullScreen) 0 else WindowInsets.Type.systemBars())
                val safe = insets.getInsets(types)
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                insets
            }
        } else if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            }
        }
        setContentView(frame)
        systemBars()
        root.addOnLayoutChangeListener { _,l,t,r,b,oldL,oldT,oldR,oldB ->
            val resized=r-l!=oldR-oldL || b-t!=oldB-oldT
            if(resized && panel==null && catalog==null)root.post{draw()}
        }
        bindService(Intent(this,Session::class.java),this,BIND_AUTO_CREATE)
    }
    private fun systemBars(){
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = window.insetsController ?: return
            if (fullScreen || blackBars) {
                bars.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                bars.hide(WindowInsets.Type.systemBars())
            } else {
                val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                bars.setSystemBarsAppearance(light, light)
                bars.show(WindowInsets.Type.systemBars())
                window.statusBarColor = Color.TRANSPARENT
                window.navigationBarColor = Color.TRANSPARENT
            }
        } else if (fullScreen || blackBars) {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        } else {
            window.statusBarColor = Color.parseColor("#fff9eb")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            window.navigationBarColor = Color.BLACK
        }
    }
    override fun onWindowFocusChanged(focused:Boolean){
        super.onWindowFocusChanged(focused)
        if(focused)refreshVolume()
        if(focused)systemBars() else cancelInput()
        if(focused && visible && !dimmed && panel==null)scheduleDim()
    }
    override fun onSaveInstanceState(out:Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("page",if(panel!=null)0 else page.ordinal)
        out.putInt("category",category)
    }
    override fun onServiceConnected(n:ComponentName,b:IBinder){
        service=(b as Session.Local).session
        service?.onVolume=::refreshVolume
        service?.onHomeRequest=::returnToDesktop
        service?.onVoiceWake={
            if(visible && panel==null) {
                cancelInput()
                inlineVoice = Screens.inline(revealed, dimmed, lastScreen)
                if (inlineVoice) scheduleDim()
                if((dimmed || lastScreen=="dark") && service?.prefs?.getBoolean("wakeLights",true)==true) {
                    clearDim()
                    scheduleDim()
                }
            }
        }
        service?.refresh={
            if(visible){
                if(service?.restricted==true) panel?.onRestricted()
                if(service?.asleep==true || service?.restricted==true) {
                    cancelInput()
                    inlineVoice=false
                    revealed=true
                    if (lastScreen != "rest" || service?.restricted != true) clearDim()
                }
                if(service?.asleep==true && service?.restricted!=true && panel==null) {
                    if(page!=Page.HOME){stopPage();page=Page.HOME}
                }
                if(dimmed && service?.prefs?.getBoolean("quietScreen",true)==false && service?.learning==null && service?.cloudStory!=true && service?.chat?.isNotEmpty()==true && service?.prefs?.getBoolean("wakeLights",true)==true){clearDim();scheduleDim()}
                draw()
            }
        }
        if(visible)activate()
    }
    override fun onServiceDisconnected(n:ComponentName){ lock();service=null }
    private fun refreshVolume() {
        playback?.volumeChanged()
        panel?.refreshVolume()
    }
    private val volumeObserver=object:android.database.ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange:Boolean) { if(visible)refreshVolume() }
    }
    override fun onResume(){
        super.onResume()
        revealed=true
        visible=true
        AccessSchedule.reconcile(this)
        contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI,true,volumeObserver)
        activate()
        refreshVolume()
    }
    override fun onPause(){
        contentResolver.unregisterContentObserver(volumeObserver)
        visible=false
        cancelInput()
        mascot?.pauseMotion()
        service?.visibility(false,dimmed || !getSystemService(PowerManager::class.java).isInteractive)
        root.keepScreenOn=false
        h.removeCallbacks(doze)
        // A permission sheet or a parent-initiated picker has its own result.
        if (panel?.waitingForSystem != true || !getSystemService(PowerManager::class.java).isInteractive) lock()
        clearDim()
        h.removeCallbacks(darken)
        playback?.stop()
        hideVoiceHint()
        super.onPause()
    }
    override fun onDestroy(){
        lock()
        service?.refresh=null
        service?.onVolume=null
        service?.onHomeRequest=null
        service?.onVoiceWake=null
        catalog?.close()
        h.removeCallbacksAndMessages(null)
        unbindService(this)
        super.onDestroy()
    }
    override fun onNewIntent(i:Intent){
        super.onNewIntent(i)
        returnToDesktop()
    }
    private fun returnToDesktop() {
        cancelInput()
        lock()
        clearDim()
        val s=service
        if(s!=null && !s.restricted) {
            s.discardInterrupted()
            if(s.asleep) s.touch()
            if(s.chat.isNotEmpty() || s.learning!=null || s.cloudStory) s.endChat()
            if(s.story!=null) s.pause()
            s.takePlayerRequest()
        }
        revealed=true
        goHome()
    }
    private fun activate(fromInput:Boolean=false){
        val s=service ?: return
        if(s.restricted){
            s.visibility(true,dimmed)
            if(page!=Page.HOME){stopPage();page=Page.HOME}
            scheduleDim()
            draw()
            return
        }
        if(s.asleep && !fromInput){draw();return}
        if(fromInput)s.touch()
        s.visibility(true,false)
        scheduleDim()
        draw()
    }
    // Consume the first tap so it cannot also start a track or enter settings.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val s=service
        if(s?.interruptedContent==true && inlineVoice && panel==null && revealed) {
            if(event.actionMasked==MotionEvent.ACTION_UP) openChat()
            return true
        }
        if(s!=null && panel==null && !s.restricted && !revealed && s.prefs.getBoolean("quietScreen",true)) {
            // Consume both taps completely. The second UP never reaches a desktop button.
            when(event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    h.removeCallbacks(singleTalk)
                    if(dimmed || s.asleep || lastScreen=="dark" || lastScreen=="quiet") {
                        clearDim()
                        activate(true)
                    } else onUserInteraction()
                    input.start(event.x,event.y,event.eventTime)
                }
                MotionEvent.ACTION_MOVE -> input.move(event.x,event.y)
                MotionEvent.ACTION_UP -> if(input.finish(event.x,event.y,event.eventTime)) revealDesktop()
                else -> input.cancelTouch()
            }
            return true
        }
        if (event.actionMasked==MotionEvent.ACTION_DOWN && service?.asleep==true && service?.restricted!=true) {
            clearDim()
            activate(true)
            return true
        }
        return super.dispatchTouchEvent(event)
    }
    override fun onUserInteraction(){
        super.onUserInteraction()
        panel?.touch()
        if (panel == null) service?.childInput()
        if(service?.restricted!=true && service?.asleep!=true) service?.touch()
        scheduleDim()
    }
    private fun scheduleDim(){
        h.removeCallbacks(darken)
        h.removeCallbacks(doze)
        if(visible && revealed && !dimmed && panel==null && !root.keepScreenOn && service?.asleep!=true && service?.restricted!=true){
            val limit = 300
            val ms=(service?.prefs?.getInt("dimSeconds",60) ?: 60).coerceIn(10,limit)*1000L
            mascot?.doze(false)
            h.postDelayed(doze,ms-4000)
            h.postDelayed(darken,ms)
        }
    }
    // Window-only fallback. A device-wide lock requires a separate, explicit grant.
    internal fun dim(){
        if(!visible || dimmed || !revealed || panel!=null || root.keepScreenOn || !hasWindowFocus())return
        if (service?.restricted==true || service?.asleep==true) return
        h.removeCallbacks(doze)
        h.removeCallbacks(darken)
        hideDesktop()
        dimmed=true
        service?.visibility(true,true)
        draw()
        if(service?.prefs?.getBoolean("lockScreen",false)==true && hasWindowFocus())
            BudAdmin.requestLock(this)
    }
    private fun clearDim(){
        h.removeCallbacks(finishQuiet)
        quietTimer.reset()
        brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        if(!dimmed)return
        dimmed=false
        if(visible)service?.visibility(true,false)
    }
    private fun light(){
        if(service?.prefs?.getBoolean("quietScreen", true)==false) revealed=true
        clearDim()
        scheduleDim()
        draw()
    }

    private fun lock(){
        if(panel==null)return
        panel?.close()
        panel=null
        root.removeAllViews()
        page=Page.HOME
        lastScreen=""
    }
    internal fun parents(){
        val s=service ?: return
        if(!visible || panel!=null || dimmed || !revealed)return
        h.removeCallbacks(darken)
        h.removeCallbacks(doze)
        hideVoiceHint()
        stopPage()
        page=Page.HOME
        cancelInput()
        barsOnBlack(false)
        val gate=ParentPanel(this,s){panel=null;cancelInput();revealed=true;s.takePlayerRequest();clearDim();goHome()}
        panel=gate
        root.removeAllViews()
        root.addView(gate.open())
        lastScreen="parents"
    }
    private fun stopPage(){
        catalog?.close();catalog=null
        playback?.stop();playback=null
        dialogPage=null
    }
    private fun open(dest:Page){
        cancelInput()
        stopPage()
        page=dest
        scheduleDim()
        draw()
    }
    private fun goHome(){
        previousList=null
        fromQueue=false
        open(Page.HOME)
    }
    internal fun library(index:Int){
        val s=service ?: return
        if(s.restricted)return
        fromQueue=index==5
        category=if(index in 0..2 && !s.shelf(index)) s.firstShelf ?: run {
            if(s.canLearn) learning() else toast("请家长先开启内容")
            return
        } else index
        open(Page.LIBRARY)
    }
    internal fun learning() { if(service?.canLearn==true && service?.restricted==false)open(Page.LEARNING) }
    internal fun tellStory(topic: String) {
        category=2
        service?.tellStory(topic)
    }
    internal fun player(){
        if(page==Page.LIBRARY && !fromQueue) previousList=category
        fromQueue=false
        open(Page.PLAYER)
    }
    internal fun openChat(){
        val s=service ?: return
        if(!visible || panel!=null || s.restricted || s.asleep)return
        cancelInput()
        val alreadyListening=inlineVoice && (s.capturing || s.handingOff)
        inlineVoice=false
        if(alreadyListening) draw() else s.beginChat()
    }
    internal fun back()=onBackPressed()
    override fun onBackPressed(){
        val s=service
        when {
            panel!=null -> panel?.back()
            s?.restricted==true -> Unit
            s?.asleep==true -> returnToDesktop()
            !revealed || dimmed -> revealDesktop()
            s?.story!=null -> s.pause()
            !s?.chat.isNullOrEmpty() -> s?.endChat()
            page==Page.LEARNING && s?.firstShelf==null -> goHome()
            page==Page.LEARNING -> library(category)
            page==Page.LIBRARY -> catalog?.navigateBack() ?: goHome()
            page==Page.PLAYER && previousList!=null -> library(previousList!!)
            page!=Page.HOME -> goHome()
            intent.hasCategory(Intent.CATEGORY_LAUNCHER) -> finish()
        }
    }
    override fun onKeyDown(k:Int,e:KeyEvent):Boolean{
        val s=service ?: return super.onKeyDown(k,e)
        if(s.restricted)return super.onKeyDown(k,e)
        val action=s.device.key(k)
        if(action.isEmpty())return super.onKeyDown(k,e)
        if(panel!=null && action!="louder" && action!="quieter")return true
        if(action=="talk") {
            if(e.repeatCount!=0)return true
            s.metrics.key()
            when (Screens.talk(s.asleep, revealed && !dimmed, s.prefs.getBoolean("quietScreen",true))) {
                Talk.HOME -> returnToDesktop()
                Talk.CHAT -> openChat()
                Talk.QUIET -> if(input.press(k,e.eventTime)) revealDesktop() else {
                    h.removeCallbacks(singleTalk)
                    clearDim()
                    draw()
                    h.postDelayed(singleTalk,QuietInput.WINDOW)
                }
            }
            return true
        }
        when(action){
            "louder" -> s.volume(1)
            "quieter" -> s.volume(-1)
            "toggle" -> if(e.repeatCount==0)s.toggle()
            "next" -> if(e.repeatCount==0)s.skip(1)
            "previous" -> if(e.repeatCount==0)s.skip(-1)
        }
        return true
    }
    override fun onKeyUp(k:Int,e:KeyEvent):Boolean {
        if(service?.device?.key(k)=="talk" && service?.restricted==false) {
            if(e.isCanceled || service?.prefs?.getBoolean("quietScreen",true)!=true) cancelInput() else input.release(k)
            return true
        }
        return super.onKeyUp(k,e)
    }
    internal fun toast(msg:String)=Toast.makeText(this,msg,Toast.LENGTH_SHORT).show()

    private var floatingHint:TextView?=null
    private fun voiceHint():TextView = floatingHint ?: TextView(this).also {
        it.setTextColor(Color.WHITE)
        it.setBackgroundColor(0xDA16384B.toInt())
        it.setPadding(24,12,24,12)
        surface.addView(it,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        floatingHint=it
    }
    private fun hideVoiceHint(){
        floatingHint?.let { surface.removeView(it) }
        floatingHint=null
    }
    private fun draw(){
        val s=service ?: return
        if(!visible || root.width<1 || root.height<1 || panel!=null)return
        if(s.chat.isEmpty() && s.takePlayerRequest()){
            previousList=null
            fromQueue=false
            page=Page.PLAYER
        }
        val v=Viewport(root.width,root.height,resources.displayMetrics.density)
        if(s.restricted || page==Page.LEARNING && !s.canLearn) page=Page.HOME
        if (page==Page.PLAYER && s.selected==null) page=Page.HOME
        if (page==Page.LIBRARY && (s.firstShelf==null || !s.access.local && category !in 0..2 ||
                category==LibraryPage.RECOMMENDED && !s.access.kids)) page=Page.HOME
        if (s.chat.isEmpty() || s.learning!=null || s.cloudStory) inlineVoice=false
        if(s.interruptedContent && !Screens.supportsVoice(lastScreen)) inlineVoice=false
        if (lastScreen=="rest" || lastScreen=="sleep") scheduleDim()
        val requested=Screens.resolve(page.name, s.restricted, s.asleep, dimmed || !revealed,
            s.prefs.getBoolean("quietScreen",true), s.story!=null, s.learning!=null, s.cloudStory,
            s.chat.isNotEmpty(), inlineVoice)
        val voice = s.handingOff || s.capturing ||
            (s.learning == null && !s.cloudStory && (s.chat.isNotEmpty() || s.thinking || s.speaking))
        val mode = if(inlineVoice && s.interruptedContent && revealed && !dimmed && !s.restricted && !s.asleep)
            lastScreen else timedScreen(requested, voice)
        barsOnBlack(mode=="quiet" || mode=="dark")
        val inPlace=inlineVoice && s.chat.isNotEmpty() && Screens.supportsVoice(mode)
        val keep=inPlace || mode=="chat" || mode=="story" || (mode=="quiet" && (voice || quietTimer.deadline>SystemClock.uptimeMillis()))
        if(root.keepScreenOn!=keep){root.keepScreenOn=keep;scheduleDim()}
        if (!inPlace) hideVoiceHint()
        if(mode=="quiet" && lastScreen==mode && root.getChildAt(root.childCount-1) is QuietOrb) {
            (root.getChildAt(root.childCount-1) as QuietOrb).update()
            return
        }
        if (inPlace && mode==lastScreen && root.childCount>0) {
            val current=root.getChildAt(root.childCount-1)
            val badge=current.findViewWithTag<TextView>("voice-status") ?: voiceHint()
            badge.text=when {
                s.speaking -> "芽芽在说话"
                s.thinking -> "想一想…"
                s.capturing && s.following -> "可以接着说"
                s.capturing || s.handingOff -> "我在听"
                else -> s.chat.take(14)
            }
            current.findViewWithTag<BudView>(BudView.TAG)?.display(when {
                s.speaking -> net.appsvc.bud.ui.child.BudMotion.Mood.TALK
                s.thinking -> net.appsvc.bud.ui.child.BudMotion.Mood.THINK
                else -> net.appsvc.bud.ui.child.BudMotion.Mood.LISTEN
            })
            return
        }
        if ((mode=="sleep" || mode=="rest") && lastScreen==mode && root.childCount>0 &&
            root.getChildAt(0).measuredWidth==root.width && root.getChildAt(0).measuredHeight==root.height) return
        if(mode=="dark" && lastScreen==mode)return
        if((mode=="chat" || mode=="narration") && lastScreen==mode && dialogPage!=null){dialogPage?.update();return}
        if(mode==Page.LIBRARY.name && catalog!=null){catalog?.refresh();return}
        stopPage()
        val old=lastSong
        val song=s.selected
        val view=when(mode){
            "quiet"->QuietOrb(this,s,::revealDesktop)
            "rest","sleep"->SleepPage(this,s,v).build { clearDim();activate(true) }
            "dark"->View(this).apply{
                setBackgroundColor(Color.BLACK)
                contentDescription="点按恢复亮度"
                setOnClickListener { light() }
            }
            "chat","narration","story"->ConversationPage(this,s,v).also{dialogPage=it}.build()
            "lesson"->LearningPage(this,s,v).current(checkNotNull(s.learning))
            Page.LEARNING.name->LearningPage(this,s,v).choices()
            Page.LIBRARY.name->LibraryPage(this,s,
                {if(fromQueue)player() else goHome()},::parents,::player).also{catalog=it}.open(category)
            Page.PLAYER.name->PlayerPage(this,s,v).also{playback=it}.build(
                old?.uri!=song?.uri, old?.uri==song?.uri && old?.favorite!=song?.favorite)
            else->LauncherPage(this,s,v).build()
        }
        lastSong=song
        val oldView=root.getChildAt(root.childCount-1)
        val animate=oldView!=null && mode!=lastScreen && mode in listOf("HOME","PLAYER","chat") &&
            lastScreen in listOf("HOME","PLAYER","chat") && !s.prefs.getBoolean("reduceMotion",false) &&
            s.prefs.getString("powerMode","normal")!="eco" && !getSystemService(PowerManager::class.java).isPowerSaveMode
        for(i in root.childCount-1 downTo 0){
            val child=root.getChildAt(i)
            child.animate().cancel()
            child.findViewWithTag<BudView>(BudView.TAG)?.pauseMotion()
            if(!animate || child!==oldView)root.removeView(child)
        }
        root.addView(view,FrameLayout.LayoutParams(-1,-1))
        if(animate){
            oldView.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            oldView.findViewWithTag<BudView>(BudView.TAG)?.tag=null
            oldView.animate().alpha(0f).setDuration(200L).withEndAction{root.removeView(oldView)}.start()
            view.alpha=.16f
            view.animate().alpha(1f).setDuration(200L).start()
        }
        // Fire once after preparation. A progress, volume or favorite redraw is not a new song.
        val now=SystemClock.uptimeMillis()
        val visiblePlayer=mode=="HOME" || mode=="PLAYER"
        val homecoming=mode=="HOME" && lastScreen.isNotEmpty() && lastScreen!="HOME"
        val changed=s.playing && song!=null && song.uri!=lastPlayingUri
        if(s.playing)lastPlayingUri=song?.uri
        if(visiblePlayer && (homecoming || changed)){
            val sway=!homecoming && changed
            val bud=view.findViewWithTag<BudView>(BudView.TAG)
            bud?.postDelayed({
                if(bud.isAttachedToWindow && root.indexOfChild(view)==root.childCount-1 && visible &&
                    !dimmed && panel==null && !s.asleep && now >= (if(sway)nextSway else nextGreeting)){
                    if(sway)nextSway=now+3000 else nextGreeting=now+1800
                    bud.greet(sway)
                }
            },160)
        }
        lastScreen=mode
    }
    override fun onRequestPermissionsResult(code:Int,names:Array<out String>,results:IntArray){
        if(code!=42)return
        val s=service ?: return
        if (panel?.systemReturned(code) != true) return
        val enabled=results.firstOrNull()==PackageManager.PERMISSION_GRANTED
        s.prefs.edit().putBoolean("mic",enabled).apply()
        if(visible || !enabled)s.microphone(enabled)
        panel?.refreshSettings()
    }
    override fun onActivityResult(code:Int,result:Int,data:Intent?){
        super.onActivityResult(code,result,data)
        if (panel?.systemReturned(code) != true) return
        if(code==74 || code==75)return
        panel?.refreshSettings()
        val uri=data?.data ?: return
        if(result!=RESULT_OK||(code !in 10..12&&code!=19))return
        val s=service ?: return
        runCatching{
            val flags=data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            contentResolver.takePersistableUriPermission(uri,if(code==19)flags else Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if(code==19){
                s.prefs.edit().putString("root",uri.toString()).remove("dir0").remove("dir1").remove("dir2").apply()
                s.scan(uri,-1)
            }else{
                val index=code-10
                s.prefs.edit().remove("root").putString("dir$index",uri.toString()).apply()
                s.scan(uri,index)
            }
            panel?.refreshSettings()
            toast("已授权，正在扫描曲库")
        }.onFailure{toast("未能保存目录权限")}
    }
}
