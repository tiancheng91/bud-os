package net.appsvc.bud.ui.child

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.access.window
import net.appsvc.bud.ui.Viewport

internal class SleepPage(home: Home, s: Session, v: Viewport) : ChildViews(home,s,v) {
    fun build(wake: () -> Unit) = line().apply {
        val rest = session.restricted
        gravity = Gravity.CENTER
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(color("#101d38"), color("#203952"), color("#112738")))
        pad(gap,gap)
        val image = BudView(home,motion).apply { display(BudMotion.Mood.SLEEP) }
        val info = line().apply {
            gravity = Gravity.CENTER
            if (rest) {
                put(label("芽芽睡着啦",if(small) 21 else 26,"#ffedbe"))
                space(dp(6))
                put(label(session.prefs.window().label+" 可以玩",15,"#ccdde9",false))
                space(dp(16))
                put(chip(R.drawable.u_lock,"家长中心","#cfdfef","#28485d",15,action=home::parents),
                    dp(148),touch)
            } else {
                put(label("已休眠 · 麦克风已关\n点一下唤醒",16,"#dce8e8",false,2))
            }
        }
        if (wide) {
            orientation = LinearLayout.HORIZONTAL
            put(image,0,MATCH_PARENT,1f)
            put(info,0,MATCH_PARENT,1f)
        } else {
            put(image,MATCH_PARENT,minOf((viewport.height*.47f).toInt(),dp(310)))
            space(dp(12))
            put(info)
        }
        if (!rest) setOnClickListener { wake() }
    }
}
