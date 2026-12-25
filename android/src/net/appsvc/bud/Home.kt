@file:Suppress("DEPRECATION","OVERRIDE_DEPRECATION")
package net.appsvc.bud

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.*
import android.os.*
import android.provider.Settings
import android.text.*
import android.util.TypedValue
import android.view.*
import android.widget.*
import java.security.*
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import android.util.Base64


class Home: Activity(),ServiceConnection {
    private lateinit var root:FrameLayout
    private var service:Session?=null
    private var keyDialog:AlertDialog?=null
    private var transfer:ParentTransfer?=null
    private var page="home"
    private var cat=0
    private var offset=0
    private var query=""
    private var visible=false
    private val cats=listOf("儿歌","音乐","故事")
    private val icons=listOf(R.drawable.ic_sun,R.drawable.ic_music,R.drawable.ic_book)
    private val colors=listOf("#ffdf87","#b2e8d2","#e2d9ff")
    private val dark="#194f42"
    private val ink="#163f35"
    private var progress:ProgressBar?=null
    private var elapsed:TextView?=null
    private val h=Handler(Looper.getMainLooper())
    private val ticker=object:Runnable {
        override fun run(){
            val s=service
            if(visible&&s!=null&&s.playing&&page=="player"&&progress!=null){
                progress?.progress=s.position
                elapsed?.text=time(s.position)
                h.postDelayed(this,1000)
            }
        }
    }
    override fun onCreate(b:Bundle?){
        super.onCreate(b)
        root=FrameLayout(this)
        root.setBackgroundColor(Color.parseColor("#fff9e9"))
        setContentView(root)
        root.addOnLayoutChangeListener { _,_,_,_,_,l,t,r,bottom ->
            if(root.width!=r-l || root.height!=bottom-t)root.post{draw()}
        }
        bindService(Intent(this,Session::class.java),this,BIND_AUTO_CREATE)
    }
    override fun onServiceConnected(n:ComponentName,b:IBinder){
        service=(b as Session.Local).session
        service?.refresh={if(visible)draw()}
        if(visible)activate()
    }
    override fun onServiceDisconnected(n:ComponentName){service=null}
    override fun onResume(){super.onResume();visible=true;activate()}
    override fun onPause(){keyDialog?.dismiss();keyDialog=null;transfer?.close();transfer=null;visible=false;h.removeCallbacks(ticker);super.onPause()}
    override fun onDestroy(){service?.refresh=null;unbindService(this);super.onDestroy()}
    override fun onNewIntent(i:Intent){super.onNewIntent(i);page="home";service?.touch();draw()}
    private fun activate(){
        val s=service ?: return
        s.touch()
        if(s.prefs.getBoolean("mic",false)&&checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)s.microphone(true)
        draw()
    }
    override fun onUserInteraction(){
        val s=service ?: return
        if(s.asleep)activate() else s.touch()
    }
    override fun onBackPressed(){
        if(service?.story!=null)service?.pause()
        else if(!service?.chat.isNullOrEmpty()) service?.endChat()
        else if(page!="home"){page="home";draw()}
        else if(intent.hasCategory(Intent.CATEGORY_LAUNCHER))finish()
    }
    override fun onKeyDown(k:Int,e:KeyEvent):Boolean{
        val s=service ?: return super.onKeyDown(k,e)
        when(s.device.key(k)){
            "louder" -> s.volume(1)
            "quieter" -> s.volume(-1)
            "talk" -> if(e.repeatCount==0)s.beginChat()
            "toggle" -> if(e.repeatCount==0)s.toggle()
            "next" -> if(e.repeatCount==0)s.skip(1)
            "previous" -> if(e.repeatCount==0)s.skip(-1)
            else -> return super.onKeyDown(k,e)
        }
        return true
    }
    private lateinit var viewport:Viewport
    private fun x(v:Int)=viewport.x(v)
    private fun y(v:Int)=viewport.y(v)
    private fun u(v:Int)=minOf(x(v),y(v))
    private fun place(v:View,l:Int,t:Int,w:Int,b:Int,action:(()->Unit)?=null){
        root.addView(v,FrameLayout.LayoutParams(x(w),y(b)).apply{leftMargin=viewport.left+x(l);topMargin=viewport.top+y(t)})
        if(action!=null)v.setOnClickListener { action() }
    }
    private fun box(color:String,r:Int=16)=GradientDrawable().apply{setColor(Color.parseColor(color));cornerRadius=u(r).toFloat()}
    private fun label(s:String,l:Int,t:Int,w:Int,b:Int,size:Int=15,bold:Boolean=true,color:String=ink,bg:String?=null,left:Boolean=false,action:(()->Unit)?=null):TextView{
        val v=TextView(this).apply{
            text=s;setTextColor(Color.parseColor(color))
            gravity=if(left)Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX,u(size).toFloat())
            paint.isFakeBoldText=bold;includeFontPadding=false
            maxLines=if(b>=50&&s.isNotEmpty())2 else 1
            ellipsize=TextUtils.TruncateAt.END
            if(bg!=null)background=box(bg)
        }
        place(v,l,t,w,b,action);return v
    }
    private fun icon(id:Int,l:Int,t:Int,side:Int,title:String,color:String=ink,bg:String?=null,pad:Int=0,action:(()->Unit)?=null){
        val v=ImageView(this)
        v.setImageResource(id);v.setColorFilter(Color.parseColor(color));v.contentDescription=title
        if(bg!=null)v.background=box(bg,side)
        val p=u(pad);v.setPadding(p,p,p,p)
        place(v,l,t,side,side,action)
    }
    private fun time(ms:Int)=java.lang.String.format(java.util.Locale.ROOT,"%02d:%02d",ms/60000,ms/1000%60)
    private fun draw(){
        val s=service ?: return
        if(root.width==0||!visible)return
        h.removeCallbacks(ticker)
        viewport=Viewport(root.width,root.height,s.device.contain)
        root.removeAllViews()
        elapsed=null;progress=null
        val mode=if(s.playing)"play" else "idle"
        val song=s.selected
        val toggle=if(s.playing)R.drawable.ic_pause else R.drawable.ic_play
        val clock=TextClock(this).apply{format12Hour="HH:mm";format24Hour="HH:mm";setTextColor(Color.parseColor(ink));setTextSize(TypedValue.COMPLEX_UNIT_PX,u(11).toFloat());gravity=Gravity.CENTER_VERTICAL}
        place(clock,16,0,50,25)
        if(s.listening)icon(R.drawable.ic_mic,155,6,13,"本地录音中") else label("关麦",138,1,31,23,10)
        val online=getSystemService(ConnectivityManager::class.java).activeNetwork!=null
        if(online)icon(R.drawable.ic_wifi,174,5,15,"网络") else label("离线",168,1,28,23,10)
        val power=getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        label(if(power in 1..100)"$power%" else "—",198,1,32,23,10)
        fun top(title:String){
            icon(R.drawable.ic_back,1,25,38,"返回",pad=9){onBackPressed()}
            label(title,41,26,158,36,16)
            icon(R.drawable.ic_home,200,25,38,"主页",pad=9){page="home";draw()}
        }
        val prompt=s.story
        if(prompt!=null){
            label("亲子故事时间",16,27,208,23,16)
            place(Bud(this,"listen"),0,50,240,92)
            label(prompt.question,12,143,216,56,15,true,bg="#ffffff")
            val hint=if(!prompt.waiting)"芽芽在说话…" else if(s.listening)"出声或点一下 · 等 8 秒" else "点一下回应 · 等 8 秒"
            label(hint,8,200,224,28,12,false)
            val last=s.lastInQueue
            label("回应芽芽",10,232,106,42,14,true,ink,if(prompt.waiting)"#b2e8d2" else "#e2ede8"){
                if(prompt.waiting)s.answerStory()
            }
            label(if(last)"结束" else "下一集",124,232,106,42,14,true,"#ffffff",dark){s.continueStory()}
            label("暂停播放",60,277,120,38,13){s.pause()}
            return
        }
        if(s.chat.isNotEmpty()){
            label("芽芽 · 模拟对话",15,25,210,22)
            place(Bud(this,"listen"),0,49,240,113)
            label(s.chat,12,164,216,64,14,false,bg="#ffffff")
            label("文字点歌",12,243,104,42,14,true,ink,"#b2e8d2"){
                val input=EditText(this).apply{hint="放点轻音乐";maxLines=2;filters=arrayOf(InputFilter.LengthFilter(64))}
                AlertDialog.Builder(this).setTitle("曲名、专辑或风格").setView(input).setNegativeButton("取消",null)
                    .setPositiveButton("点播"){_,_->s.askLibrary(input.text.toString())}.show()
            }
            label("结束对话",124,243,104,42,14,false,"#ffffff",dark){s.endChat()}
            return
        }
        when(page){
            "home"->{
                val hero=View(this)
                hero.background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0x00fff9e9,0xffd4eee0.toInt())).apply{
                    cornerRadii=floatArrayOf(0f,0f,0f,0f,x(95).toFloat(),y(23).toFloat(),x(95).toFloat(),y(23).toFloat())
                }
                label("搜曲库",67,1,64,23,11,true,dark,"#fffef7"){
                    val field=EditText(this).apply{hint="如 英文 舒缓";setSingleLine();filters=arrayOf(InputFilter.LengthFilter(64))}
                    AlertDialog.Builder(this).setTitle("曲名、专辑或标签").setView(field)
                        .setNegativeButton("取消",null).setPositiveButton("搜索"){_,_->
                            query=field.text.toString().trim()
                            if(query.isNotEmpty()){cat=4;offset=0;page="list";draw()}
                        }.show()
                }
                place(hero,0,25,240,102)
                place(Bud(this,mode),0,24,240,82)
                label(if(s.asleep)"已休眠" else "你好，我是芽芽",20,104,200,22,13)
                val hit=View(this)
                hit.contentDescription="模拟对话，长按三秒进入家长设置"
                place(hit,0,25,240,102){s.beginChat()}
                val settings=Runnable{if(visible){hit.isPressed=false;pin()}}
                hit.setOnTouchListener { v,e->
                    when(e.actionMasked){
                        MotionEvent.ACTION_DOWN->{v.isPressed=true;v.postDelayed(settings,3000)}
                        MotionEvent.ACTION_UP->{v.removeCallbacks(settings);if(v.isPressed)v.performClick();v.isPressed=false}
                        MotionEvent.ACTION_CANCEL->{v.removeCallbacks(settings);v.isPressed=false}
                    };true
                }
                label("♥  我喜欢",8,130,107,30,13,true,"#963955","#ffe0e2"){cat=3;page="list";offset=0;draw()}
                label("猜你喜欢",122,130,110,30,13,true,"#ffffff",dark){
                    if(s.playRecommended()){page="player";draw()}else toast("请先添加儿歌")
                }
                for(i in cats.indices){
                    val l=8+i*77
                    label("",l,166,70,72,bg=colors[i]){cat=i;page="list";offset=0;draw()}.contentDescription=cats[i]
                    icon(icons[i],l+21,176,28,cats[i])
                    label(cats[i],l,207,70,22,14)
                }
                label("",8,247,224,62,bg=dark){page="player";draw()}
                val sub=when{ s.status.isNotEmpty()->s.status;song==null->"长按芽芽 3 秒";s.playing->"正在播放 · "+cats[song.category];else->"继续收听 · "+cats[song.category] }
                label(sub,20,254,149,20,11,false,"#c6e8d8",left=true)
                label(song?.title?:"添加本地曲库",20,275,149,24,15,true,"#ffffff",left=true)
                icon(toggle,179,257,42,"播放或暂停",ink,"#ffdc72",10){if(song==null)pin() else s.toggle()}
            }
            "list"->{
                top(when(cat){3->"我喜欢";4->query;else->cats[cat]})
                val all=when(cat){
                    3->s.songs.filter{it.favorite}
                    4->searchText(s.songs,query)
                    else->s.songs.filter{it.category==cat}
                }
                if(all.isEmpty()){
                    place(Bud(this,"idle"),0,74,240,102)
                    label(when(cat){3->"点播放器爱心收藏";4->"没有找到，换个词试试";else->"还没有"+cats[cat]},10,178,220,30,16)
                    if(cat<3)label("家长添加目录",50,230,140,43,14,true,"#ffffff",dark){pin()}
                }else{
                    if(offset>=all.size)offset=0
                    all.drop(offset).take(3).forEachIndexed { i,item->
                        val t=67+i*68
                        label("",8,t,224,62,bg=if(item==song)"#e3f2e7" else "#fffdf7"){page="player";s.play(item,all.size,subset=all);draw()}.contentDescription=item.title
                        icon(icons[item.category],14,t+8,46,cats[item.category],ink,colors[item.category],10)
                        val sub=listOf(item.artist,item.album.ifEmpty{item.groupName.substringAfterLast('/')},item.genre,item.language,item.tempo,item.scene).filter(String::isNotBlank).joinToString(" · ")
                        label(item.title,68,t+8,134,if(sub.isEmpty())46 else 25,15,true,left=true)
                        if(sub.isNotEmpty())label(sub,68,t+33,134,20,11,false,"#53776c",left=true)
                        icon(R.drawable.ic_play,206,t+22,17,"播放")
                    }
                    label("上一页",8,275,64,38,12){offset=maxOf(0,offset-3);draw()}
                    label("${offset/3+1} / ${(all.size+2)/3}",72,275,96,38,12,false)
                    label("下一页",168,275,64,38,12){if(offset+3<all.size)offset+=3;draw()}
                }
            }
            "player"->{
                top((song?.let{cats[it.category]}?:"曲库")+if(s.playing)" · 播放中" else " · 已暂停")
                place(Bud(this,mode),0,63,240,105)
                label(song?.title?:"请先导入音频",10,167,179,33,18)
                if(song!=null)label(if(song.favorite)"♥" else "♡",190,163,44,40,24,false,"#b5385b","#ffe4e6"){
                    s.toggleFavorite()
                }.contentDescription=if(song.favorite)"取消收藏" else "收藏"
                progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).also{
                    it.max=maxOf(1,s.duration);it.progress=s.position
                    it.progressTintList=android.content.res.ColorStateList.valueOf(0xfff68340.toInt())
                    place(it,20,204,200,11)
                }
                if(s.playing)h.postDelayed(ticker,1000)
                elapsed=label(time(s.position),20,215,45,18,12,false)
                label(time(s.duration),175,215,45,18,12,false)
                icon(R.drawable.ic_prev,25,242,48,"上一首",pad=13){s.skip(-1)}
                icon(toggle,93,238,55,"播放或暂停","#ffffff",dark,16){if(song==null)pin() else s.toggle()}
                icon(R.drawable.ic_next,167,242,48,"下一首",pad=13){s.skip(1)}
                label(s.status,8,295,224,22,11,false)
            }
        }
    }
    private fun pin(){
        val prefs=service?.prefs ?: return
        if(prefs.getLong("pinUntil",0)>System.currentTimeMillis()){toast("请稍后再试");return}
        val saved=prefs.getString("pin",null)
        val entry=EditText(this).apply {
            inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters=arrayOf(InputFilter.LengthFilter(8))
            hint="4 到 8 位数字"
        }
        AlertDialog.Builder(this).setTitle(if(saved==null)"设置家长 PIN" else "输入家长 PIN").setView(entry)
            .setNegativeButton("返回",null).setPositiveButton("确定"){_,_->
                val value=entry.text.toString()
                if(!value.matches(Regex("[0-9]{4,8}"))){toast("需要 4 到 8 位数字");return@setPositiveButton}
                val salt=if(saved==null)ByteArray(16).also{SecureRandom().nextBytes(it)} else Base64.decode(saved.substringBefore(':'),Base64.NO_WRAP)
                val digest=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(PBEKeySpec(value.toCharArray(),salt,30000,256)).encoded
                val code=Base64.encodeToString(salt,Base64.NO_WRAP)+":"+Base64.encodeToString(digest,Base64.NO_WRAP)
                if(saved==null)prefs.edit().putString("pin",code).apply()
                if(saved==null||MessageDigest.isEqual(code.toByteArray(),saved.toByteArray())){
                    prefs.edit().remove("pinFail").remove("pinUntil").apply()
                    settings()
                }else{
                    val n=prefs.getInt("pinFail",0)+1
                    prefs.edit().putInt("pinFail",n%5).putLong("pinUntil",if(n>=5)System.currentTimeMillis()+60000 else 0L).apply()
                    toast("PIN 有误")
                }
            }.show()
    }
    private fun toast(msg:String)=Toast.makeText(this,msg,Toast.LENGTH_SHORT).show()
    private fun settings(){
        val s=service ?: return
        val active=s.prefs.getBoolean("mic",false)
        val seconds=Settings.System.getInt(contentResolver,Settings.System.SCREEN_OFF_TIMEOUT,0)/1000
        val buttons=s.prefs.getBoolean("buttonDuringPlayback",false)
        val saver=s.screenMicOnly
        val interactive=s.prefs.getBoolean("storyInteraction",false)
        val choices=arrayOf("添加儿歌","添加音乐","添加故事","重扫曲库",if(active)"关闭麦克风" else "开启本地唤醒","音量上限","熄屏 ${seconds} 秒 · 建议 30 秒","系统默认桌面","结束会话","授权芽芽总目录","Wi-Fi 传歌","修正当前曲目标签",if(interactive)"关闭故事互动" else "开启故事互动 · 等 8 秒",if(saver)"恢复熄屏唤醒" else "省电 · 熄屏时关麦","空闲休眠 · ${s.idleMinutes} 分钟","DeepSeek 密钥",if(buttons)"恢复播放中语音唤醒" else "防误唤醒 · 播放时仅按键")
        val order=listOf(14,12,4,13,16,15,9,10,3,11,5,6,0,1,2,7,8)
        val menu=AlertDialog.Builder(this).setTitle("家长设置 · ${s.device.id}").setItems(order.map{choices[it]}.toTypedArray()){_,index->
            val i=order[index]
            when(i){
                in 0..2,9->{
                    val intent=Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                    if(i==9)intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    runCatching{startActivityForResult(intent,10+i)}.onFailure{toast("系统没有目录选择器")}
                }
                3->{
                    val tree=s.prefs.getString("root",null)
                    if(tree!=null)s.scan(Uri.parse(tree),-1) else for(j in cats.indices)s.prefs.getString("dir$j",null)?.let{s.scan(Uri.parse(it),j)}
                }
                16->{
                    s.prefs.edit().putBoolean("buttonDuringPlayback",!buttons).apply()
                    s.updateWakePolicy()
                    toast(if(buttons)"已恢复播放中唤醒" else "播放时请点芽芽或按语音键")
                }
                15->keyDialog=ParentKeyDialog.open(this)
                14->{
                    val entry=EditText(this).apply{
                        inputType=InputType.TYPE_CLASS_NUMBER
                        filters=arrayOf(InputFilter.LengthFilter(3))
                        setText(s.idleMinutes.toString());selectAll()
                    }
                    val panel=AlertDialog.Builder(this).setTitle("空闲休眠 · 分钟")
                        .setMessage("1 到 120 分钟。自动换歌不延时。").setView(entry)
                        .setNegativeButton("取消",null).setNeutralButton("默认 ${s.device.idleMinutes}"){_,_->s.setIdleMinutes(s.device.idleMinutes)}
                        .setPositiveButton("保存"){_,_->
                            val minutes=entry.text.toString().toIntOrNull()
                            if(minutes==null||minutes !in 1..120)toast("请输入 1 到 120")
                            else {s.setIdleMinutes(minutes);toast("空闲 $minutes 分钟后休眠")}
                        }.show()
                    h.postDelayed({if(panel.isShowing)panel.dismiss()},30000)
                }
                13->{
                    s.prefs.edit().putBoolean("screenMicOnly",!saver).apply()
                    toast(if(saver)"熄屏后保留已授权的唤醒" else "熄屏关麦，仍可播放音乐")
                }
                12->{
                    s.prefs.edit().putBoolean("storyInteraction",!interactive).apply()
                    if(interactive)s.continueStory()
                    toast(if(interactive)"已关闭故事互动" else "故事结束后提问，等 8 秒")
                }
                11->s.selected?.let{correct(s,it)} ?: toast("请先选择一首音频")
                10->{
                    val tree=s.prefs.getString("root",null)
                    if(tree==null)toast("请先授权芽芽总目录")
                    else if(contentResolver.persistedUriPermissions.none{it.uri.toString()==tree&&it.isWritePermission})toast("请重新授权可写目录")
                    else{
                        transfer?.close()
                        transfer=ParentTransfer(this,s,Uri.parse(tree)).also{it.open()}
                    }
                }
                4->if(active)setMic(false) else if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)setMic(true)
                    else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),42)
                5->AlertDialog.Builder(this).setItems(arrayOf("25%","50%","75%","100%")){_,p->
                    s.prefs.edit().putInt("cap",(p+1)*25).apply();s.volume()
                }.show()
                6,7->runCatching{startActivity(Intent(if(i==6) Settings.ACTION_DISPLAY_SETTINGS else Settings.ACTION_HOME_SETTINGS))}.onFailure{toast("固件未提供该设置")}
                8->s.sleep()
            }
        }.show()
        h.postDelayed({if(menu.isShowing)menu.dismiss()},30000)
    }
    private fun correct(s:Session,item:Song){
        val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val names=listOf("专辑","歌手","风格","语言","类型","人声","节奏","场景")
        val values=listOf(item.album,item.artist,item.genre,item.language,item.contentType,item.vocal,item.tempo,item.scene)
        val fields=names.mapIndexed{i,name->
            panel.addView(TextView(this).apply{text=name})
            EditText(this).apply{
                setSingleLine()
                filters=arrayOf(InputFilter.LengthFilter(128))
                setText(values[i])
                panel.addView(this)
            }
        }
        val options=listOf("自动选择") + storyClips.keys
        val question=if(item.category==2) Spinner(this).also{picker->
            panel.addView(TextView(this).apply{text="故事结束提问"})
            picker.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,options)
            if(item.customQuestion)picker.setSelection(options.indexOf(item.question).coerceAtLeast(0))
            panel.addView(picker)
        } else null
        val dialog=AlertDialog.Builder(this).setTitle(item.title).setView(ScrollView(this).apply{addView(panel)})
            .setNegativeButton("取消",null).setNeutralButton("重置"){_,_->s.correct(item,CatalogTags())}
            .setPositiveButton("保存"){_,_->
                val v=fields.map{it.text.toString().trim()}
                s.correct(item,CatalogTags(album=v[0],artist=v[1],genre=v[2],language=v[3],
                    contentType=v[4],vocal=v[5],tempo=v[6],scene=v[7],
                    question=question?.takeIf{it.selectedItemPosition>0}?.selectedItem?.toString().orEmpty()))
            }.show()
        h.postDelayed({if(dialog.isShowing)dialog.dismiss()},120000)
    }
    private fun setMic(on:Boolean){
        val s=service ?: return
        s.prefs.edit().putBoolean("mic",on).apply()
        if(visible||!on)s.microphone(on)
        draw()
    }
    override fun onRequestPermissionsResult(code:Int,names:Array<out String>,results:IntArray){
        if(code==42)setMic(results.firstOrNull()==PackageManager.PERMISSION_GRANTED)
    }
    override fun onActivityResult(code:Int,result:Int,data:Intent?){
        super.onActivityResult(code,result,data)
        val uri=data?.data ?: return
        if(result!=RESULT_OK||(code !in 10..12&&code!=19))return
        val s=service ?: return
        runCatching{
            val flags=data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            contentResolver.takePersistableUriPermission(uri,if(code==19)flags else Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if(code==19){
                s.prefs.edit().putString("root",uri.toString()).remove("dir0").remove("dir1").remove("dir2").apply()
                s.scan(uri,-1);page="home";draw()
                return
            }
            s.prefs.edit().remove("root").putString("dir${code-10}",uri.toString()).apply()
            cat=code-10;offset=0;page="list"
            s.scan(uri,cat)
        }.onFailure{toast("未能保存目录权限")}
    }
}
