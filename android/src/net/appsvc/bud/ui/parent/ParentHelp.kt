package net.appsvc.bud.ui.parent

import android.view.View
import android.widget.LinearLayout
import net.appsvc.bud.Home
import net.appsvc.bud.Session
import net.appsvc.bud.voice.ConversationPolicy
import net.appsvc.bud.voice.VoiceProfile

/** Local explanations only. Reading a topic never opts into voice or changes a preset. */
internal class ParentHelp(home: Home, private val session: Session) : ParentViews(home) {
    fun render(body: LinearLayout) = with(body) {
        val prefs = session.prefs
        val mic = prefs.getBoolean("mic", false)
        val online = prefs.getBoolean(VoiceProfile.ONLINE, false)
        val follow = prefs.getInt("followSeconds", 8)
        val dim = prefs.getInt("dimSeconds", 60)
        val timer = session.sleepRemainingMinutes
        val sleep = when {
            timer > 0 -> "定时还剩约 $timer 分钟，操作不会延长。"
            prefs.getBoolean("stayCharging", false) -> "充电时保持待机，拔电后空闲 ${session.idleMinutes} 分钟休眠。"
            else -> "${session.sleepLabel}，到时停播、关麦。"
        }
        val speech = when {
            !mic -> "本地唤醒已关。"
            timer > 0 && prefs.getBoolean("timerMuteMic", false) -> "定时期间关麦。"
            !online -> "本地唤醒已开，在线对话已关。"
            follow <= 0 -> "每次说话前都要唤醒。"
            else -> "普通问答后最多可接话 ${follow} 秒。"
        }
        put(line().apply {
            background = shape(0xffdff2df.toInt())
            pad(14, 12)
            put(label("按你现在的设置", bold = true))
            gap(6)
            put(label("$speech\n${dim} 秒后暗屏。$sleep", font - 1).apply { setLineSpacing(0f, 1.2f) })
        })
        note("点问题看说明，再点一次收起")
        question("为什么屏幕中间只有一团微光？",
            "这是黑屏听音。空闲 10 秒后动画消失，亮度降至最低，语音交互时再次显示。唤醒词不会主动切换到黑屏。双击屏幕或快速连按两次对话键，可查看原界面。单按对话键按原有权限说话，单点屏幕不会录音。暗屏后自动恢复。家长中心可关闭「息屏动画」，正常亮屏时单按 A 键进入对话页，唤醒词留在主页或播放页。")
        question("第一次用，怎么给宝宝放儿歌？",
            "在「曲库管理」授权芽芽总目录，把文件放到里面的「儿歌」文件夹，再点「重扫曲库」。也可以用同一网络下的电脑打开「Wi-Fi 传歌」显示的网址。\n\n在「首页与动效」选「宝宝听」，在首页选歌或续播。只听本地音乐可关麦，不用配密钥。")
        question("陪伴阶段怎么选？",
            "在「AI 语音与对话」选择。刚开始听声音用「听儿歌」，开始模仿词语选「学说话」，爱问为什么选「爱探索」。还没填生日时，启蒙内容会参考陪伴阶段。")
        question("怎么让芽芽陪宝宝学？",
            "在「启蒙与成长」选择时长、主题和技能。主题选「自动挑选」时，开启「记录陪伴内容」就能安排复习。启蒙故事用内置短故事，早教儿歌从本地播放。\n\n未开学习语音合成时，可以照着卡片读给宝宝听，再标记已读。开启后，首次朗读可能收费，已有缓存优先复用。芽芽会停一下，留给宝宝模仿，不会录下跟读。")
        question("成长记录里能看到什么？",
            "在「启蒙与成长」打开「记录陪伴内容」，可以查看近 30 天播完的示范、儿歌和家长标记读完的卡片。芽芽无法区分大人和宝宝的声音，不评价孩子是否学会。普通聊天和点歌不计入。")
        question("没有故事文件也能听吗？",
            "可以。在「AI 语音与对话」保存 DeepSeek 密钥，在「可用时间与内容」打开「云故事」。回到首页，进「故事」或「选内容 → 故事」，展开「芽芽讲故事」，点「讲一个」按年龄自动选题，或点「指定主题」。也可在对话时说“讲个小鸭坐火车的故事”。讲完就停。点「结束故事」可随时停止。无需开麦。")
        question("什么时候能直接说话？",
            "耳朵图标表示只在本机等“你好芽芽”。出现波形说明正在收音。在「自己选」模式开启在线语音后，也能在首页和播放页点芽芽说话。看到「可直接接着说」才能免唤醒接话。时间到了，要重新喊芽芽。\n\n" +
                if (follow <= 0) "你已关闭连续对话。如果想接着说，在「唤醒与休眠」里选择等待秒数。"
                else "按当前设置，普通问答最多等 $follow 秒，点歌等 ${ConversationPolicy.waitSeconds(follow, "play_match")} 秒，调音量等 ${ConversationPolicy.waitSeconds(follow, "volume")} 秒。怕误收旁人的话，可以在「唤醒与休眠」关闭连续对话。")
        question("怎么打断芽芽讲故事？",
            "开启本地语音唤醒后，回答、编故事或朗读时都可以喊“你好芽芽”。已开在线对话时可以直接接着说新要求，没开时只停止故事。被打断的故事不会自动续讲。\n\n如果设了「播放时仅按键唤醒」，请点芽芽、按对话键或点「结束故事」。关麦时仍可点「结束故事」。")
        question("喊芽芽没反应，检查哪里？",
            "先点亮屏幕。如果显示「已休眠」，点一下唤醒。到「AI 语音与对话」打开本地语音唤醒，允许麦克风权限。问答和语音点歌还需联网、保存 DeepSeek 密钥并允许在线对话。\n\n退出家长中心再试，设置期间会暂停唤醒。只有放歌时喊不动？检查「唤醒与休眠」里的「播放时仅按键唤醒」。暗屏后喊不动？检查「暗屏后仍可唤醒」和「定时期间关麦」。")
        question("暗屏、锁屏和休眠有什么区别？",
            "暗屏会调低亮度，音乐可以继续。想真正熄屏，去「唤醒与休眠」里的「暗屏与锁屏」设置系统熄屏时间。锁屏后可能要手动解锁。\n\n休眠会停播、关麦，喊芽芽也听不到。先按键或亮屏点一下。")
        question("想让儿歌放半小时就停？",
            "在「唤醒与休眠」打开「睡眠定时器」，选 30 分钟，马上开始倒计时。它优先于空闲休眠和充电待机。睡前可打开「定时期间关麦」。\n\n平时用「空闲休眠」，有人操作会重新计时，自动换歌不会。")
        question("节能、日常、常驻怎么选？",
            "用电池又想省电，选「节能」，暗屏后关麦，放歌时用按键唤醒。平时选「日常陪伴」。插电时想一直待机，选「常驻陪伴」。\n\n切换模式会重设暗屏、接话、唤醒方式和休眠时间。请先选模式，再微调。")
        question("为什么音乐和芽芽一起变小了？",
            "它们共用系统媒体音量。在「播放音量」调一次就好。系统静音时，儿歌、故事和芽芽都听不到。接上蓝牙音箱后，音量以当前设备显示为准。")
        question("需要密钥吗？会保存录音吗？",
            "只听本地音频无需密钥。在线对话只需一把 DeepSeek 密钥。开启后，有效语音会交给 DeepSeek 识别、回答和朗读，可能收费。\n\n「AI 语音与对话」里的「对话记录」默认关闭。开启后本机加密保存近 30 天问答文字，不保存提示词和录音。关闭后不再新增，旧记录仍会到期，可手动清空。用量按日永久汇总。")
        question("怎么设置宝宝生日和技能？",
            "打开「陪伴与技能」。生日选填，只在本机计算年龄。想让芽芽解释原因、示范说话或教一个英文词，可以分别开启。芽芽讲故事可能占用较多 AI 语音生成额度。可在家长中心的「AI 用量与费用」按日查看。")
        question("定时提醒和睡眠定时器有什么不同？",
            "在「陪伴与技能」开启定时提醒，再说“十分钟后提醒我喝水”。到时芽芽轻响一次，有准备好的语音就接着说。不会打开麦克风。系统省电或静音可能让你听不到提醒。想让音乐自动停止，请用「唤醒与休眠」里的睡眠定时器。")
        question("收藏和推荐歌单有什么区别？",
            "收藏是你点过爱心的歌。推荐歌单会混合收藏、常听和少听的歌，没听过的更容易入选。打开歌单可以先看，选曲或点「全部播放」才会响。")
    }

    private fun LinearLayout.question(title: String, answer: String) = card {
        val detail = label(answer, font - 1, muted).apply {
            setLineSpacing(0f, 1.25f)
            pad(6, 9)
            visibility = View.GONE
        }
        val mark = label("＋", font + 2, green)
        put(line(true).apply {
            minimumHeight = dp(50)
            pad(6, 8)
            put(label(title, bold = true), 0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            put(mark, dp(24))
            contentDescription = "${title}展开"
            click {
                val expand = detail.visibility != View.VISIBLE
                detail.visibility = if (expand) View.VISIBLE else View.GONE
                mark.text = if (expand) "－" else "＋"
                contentDescription = title + if (expand) "收起" else "展开"
            }
        })
        put(detail)
    }
}
