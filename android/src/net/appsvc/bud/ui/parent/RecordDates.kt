package net.appsvc.bud.ui.parent

import android.app.DatePickerDialog
import android.view.Gravity
import android.widget.LinearLayout
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import net.appsvc.bud.Home
import net.appsvc.bud.R

/** Local civil dates. Only the detail view has a rolling retention boundary. */
internal class RecordDates(home: Home, private val details: Boolean) : ParentViews(home) {
    private val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private var picker: DatePickerDialog? = null
    private fun today() = Calendar.getInstance(Locale.US).apply {
        set(Calendar.HOUR_OF_DAY, 12)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    private fun first() = today().apply {
        if (details) add(Calendar.DAY_OF_MONTH, -29) else set(1900, 0, 1)
    }

    fun close() { picker?.dismiss(); picker = null }

    fun attach(body: LinearLayout, initial: Long?, load: (String, Long) -> Unit) {
        val tools = line()
        with(body) { put(tools) }
        val current = today()
        if (initial != null) current.timeInMillis = initial
        fun display() {
            val min = first()
            val max = today()
            current.timeInMillis = current.timeInMillis.coerceIn(min.timeInMillis, max.timeInMillis)
            val date = format.format(current.time)
            tools.removeAllViews()
            tools.card {
                item(R.drawable.u_book, date, "选择日期") {
                    picker = DatePickerDialog(home, { _, y, m, d ->
                        if (tools.isAttachedToWindow) {
                            current.set(y,m,d)
                            display()
                        }
                    }, current.get(Calendar.YEAR), current.get(Calendar.MONTH), current.get(Calendar.DAY_OF_MONTH)).apply {
                        datePicker.minDate = min.apply { set(Calendar.HOUR_OF_DAY,0) }.timeInMillis
                        datePicker.maxDate = max.apply { set(Calendar.HOUR_OF_DAY,23) }.timeInMillis
                        show()
                    }
                }
                put(line(true).apply {
                    fun button(title: String, on: Boolean, action: () -> Unit) {
                        put(label(title,font-1,if(on) green else muted,true).apply {
                            gravity = Gravity.CENTER
                            minHeight = dp(48)
                            if (on) click(action) else alpha = .5f
                        },0,weight=1f)
                    }
                    button("前一天", current.after(min)) { current.add(Calendar.DATE,-1); display() }
                    button("今天", true) { current.timeInMillis = today().timeInMillis; display() }
                    button("后一天", current.before(max)) { current.add(Calendar.DATE,1); display() }
                })
            }
            load(date, current.timeInMillis)
        }
        display()
    }
}
