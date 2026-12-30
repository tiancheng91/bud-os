package net.appsvc.bud.ui.child

import mobile.Mobile
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.ui.Viewport
import net.appsvc.bud.catalog.Song
import net.appsvc.bud.catalog.searchText

import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.roundToInt

/** One searchable, read-only catalog. Only the host can open the parent gate. */
internal class LibraryPage(
    home: Home, private val s: Session, private val back: () -> Unit,
    private val parent: () -> Unit, private val player: () -> Unit
) : ChildViews(home, s, home.resources.displayMetrics.let { screen ->
    val area = home.findViewById<View>(android.R.id.content)
    Viewport(area.width.takeIf { it > 0 } ?: screen.widthPixels,
        area.height.takeIf { it > 0 } ?: screen.heightPixels, screen.density)
}) {
    companion object { const val RECOMMENDED = 6 }
    private val mediaNames = categories.take(2) + s.access.storyTitle
    private val names = mediaNames + listOf("收藏", "搜曲库", "播放列表", "推荐歌单")
    private val width = (viewport.width / viewport.unit).roundToInt()
    private val height = (viewport.height / viewport.unit).roundToInt()
    private val square = if (small) touch else dp(52)
    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private fun panel(vertical: Boolean = false) = line(!vertical).apply {
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun flex(h: Int = match) = LinearLayout.LayoutParams(0, h, 1f)
    private fun text(value: String, size: Int = 16, tint: String = ink, bold: Boolean = true) =
        label(value, size, tint, bold).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun button(res: Int, name: String, action: () -> Unit) = circle(res, name, ink, null, square, action)

    private val root = panel(true)
    private val header = panel()
    private val split = viewport.splitContent
    private val tabs = panel(split)
    private val rail = line()
    private val tabScroll = ScrollView(home)
    private val list = ListView(home)
    private val intro = panel(true)
    private val footer = panel()
    private val rows = Rows()
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var searchJob: Future<*>? = null
    private var serial = 0
    private var searchField: EditText? = null
    private var storyField: EditText? = null
    private var keyword = ""
    private var category = 0
    private var albumsOnly = false
    private var album: String? = null
    private var source: List<Song>? = null
    private var items = emptyList<Song>()
    private var albums = emptyList<Song>()
    private var previousSelection: Song? = null
    private var previousPlaying = false

    /** 0–2 browse the folders, 3 favorites, 4 direct search, 5 the active queue, 6 a recommendation preview. */
    fun open(category: Int): View {
        this.category = if (category in 0..2 && !s.shelf(category)) s.firstShelf ?: 3 else category
        root.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(color("#e4f4ec"), color(cream), color(cream)))
        val margin = if (split) gap else maxOf(gap, dp((width - 850) / 2))
        root.setPadding(margin, 0, margin, 0)
        root.addView(header, match, square)
        if (!split) root.addView(tabs, match, square)
        list.addHeaderView(intro, null, false)
        list.itemsCanFocus = true
        list.adapter = rows
        list.divider = null
        list.isVerticalScrollBarEnabled = true
        if (split) {
            tabScroll.addView(tabs,match,wrap)
            rail.setPadding(0,0,gap,dp(4))
            rail.fill(tabScroll)
            rail.put(footer,match,square+dp(8))
            root.fill(line(true).apply {
                put(rail,viewport.railWidth+gap,match)
                fill(list)
            })
        } else {
            root.fill(list)
            root.addView(footer, LinearLayout.LayoutParams(match, dp(if (small) 58 else 80)).apply {
                topMargin = dp(5)
                bottomMargin = gap
            })
        }
        reload()
        return root
    }

    fun close() {
        hideKeyboard()
        serial++
        searchJob?.cancel(true)
        worker.shutdownNow()
    }

    fun navigateBack() {
        when {
            searchField != null && category != 4 -> {
                hideKeyboard()
                searchField = null
            }
            album != null -> album = null
            albumsOnly -> albumsOnly = false
            else -> return back()
        }
        reload()
    }

    private fun hideKeyboard() {
        val input = storyField?.takeIf { it.hasFocus() } ?: searchField ?: return
        home.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
    }

    private fun searchInput() = EditText(home).apply {
        hint = "歌名、专辑或风格"
        setSingleLine()
        filters = arrayOf(InputFilter.LengthFilter(64))
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        setTextColor(color(ink))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * viewport.unit)
        setOnEditorActionListener { _, action, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (action == EditorInfo.IME_ACTION_SEARCH || enter) { submitSearch(); true } else false
        }
    }

    private fun reload() {
        if (storyField != null) hideKeyboard()
        storyField = null
        header.removeAllViews()
        tabs.removeAllViews()
        header.addView(button(R.drawable.u_left, "返回", ::navigateBack), square, square)
        if (category == 4 || searchField != null) {
            val field = searchField ?: searchInput()
            searchField = field
            header.addView(field, flex())
            header.addView(button(R.drawable.u_search, "搜索", ::submitSearch), square, square)
            field.post {
                if (field.isAttachedToWindow && field.requestFocus())
                    home.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0)
            }
            tabs.visibility = View.GONE
        } else {
            val title = album?.substringAfterLast('/') ?: if (albumsOnly) "全部专辑" else names[category]
            header.addView(text(title, 18).apply { gravity = Gravity.CENTER }, flex())
            if (s.access.local) header.addView(button(R.drawable.u_search, "搜曲库") {
                searchField = searchInput()
                keyword = ""
                reload()
            }, square, square)
            if (!s.access.local) header.addView(View(home),square,square)
            tabs.visibility = if(category==RECOMMENDED && !split) View.GONE else View.VISIBLE
            (mediaNames + listOf("收藏", "启蒙")).forEachIndexed { index, label ->
                if (index in 0..2 && !s.shelf(index) || index == 4 && !s.canLearn) return@forEachIndexed
                if (index == 3 && !s.access.local) return@forEachIndexed
                val active = category == index
                val tab = text(label, if (small) 13 else 15, if (active) cream else ink).apply {
                    gravity = Gravity.CENTER
                    isSelected = active
                    contentDescription = label
                    if (active) background = box(ink, 20)
                    tap(contentDescription.toString()) {
                        if (index==4) { home.learning(); return@tap }
                        category = index
                        albumsOnly = false
                        album = null
                        reload()
                    }
                }
                if (split) tabs.addView(tab,match,square)
                else tabs.addView(tab, flex(square - dp(4)))
            }
        }
        source = null
        refresh()
        list.setSelection(0)
    }

    private fun submitSearch() {
        hideKeyboard()
        keyword = searchField?.text?.toString()?.trim().orEmpty()
        source = null
        refresh()
        list.setSelection(0)
    }

    fun refresh() {
        if (worker.isShutdown) return
        val selected = s.selected
        val playing = s.canPauseTrack
        val search = searchField != null
        val snapshot = if (!search && category == 5) s.currentQueue else s.songs
        val dataChanged = snapshot !== source
        if (dataChanged) {
            source = snapshot
            val token = ++serial
            searchJob?.cancel(true)
            if (search && keyword.isNotEmpty()) {
                show(emptyList(), "正在搜索…")
                val term = keyword
                searchJob = worker.submit {
                    val result = searchText(snapshot, term)
                    main.post { if (token == serial) show(result, "没找到，换个词试试") }
                }
            } else {
                val tracks = when {
                    search -> emptyList()
                    category == RECOMMENDED -> s.recommendations()
                    category == 5 -> snapshot
                    category == 3 -> snapshot.filter { it.favorite }
                    else -> snapshot.filter { it.category == category }
                }
                show(tracks, when {
                    search -> "试试「英文 舒缓」"
                    category == 3 -> "点爱心，就能在这里找到它"
                    category == 5 -> "先选一首来听吧"
                    else -> "还没有" + names[category]
                })
            }
        } else if (previousSelection != selected) rows.notifyDataSetChanged()
        if (previousSelection != selected || previousPlaying != playing || dataChanged) updateFooter()
        previousSelection = selected
        previousPlaying = playing
    }

    private fun Song.group() = album.ifBlank { groupName }
    private fun Song.label() = album.ifBlank { groupName.substringAfterLast('/') }

    private fun cloudShelf() {
        val card = panel(true).apply {
            background = box("#e8e3fa", 18)
            pad(dp(10),dp(5))
        }
        val actions = panel().apply { visibility = View.GONE }
        val custom = panel(true).apply { visibility = View.GONE }
        val title = chip(R.drawable.u_book, "芽芽讲故事", "#534180", size = 16) {
            hideKeyboard()
            custom.visibility = View.GONE
            actions.visibility = if (actions.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        card.addView(title, match, square)
        actions.addView(chip(R.drawable.u_play, "讲一个", cream, "#645392") {
            home.tellStory("自动")
        }, flex(square))
        actions.space(dp(6))
        actions.addView(chip(R.drawable.u_book, "指定主题", "#534180", "#fffbf1") {
            actions.visibility = View.GONE
            custom.visibility = View.VISIBLE
            val field = storyField ?: EditText(home).apply {
                isFocusableInTouchMode = true
                hint = "比如，小鸭坐火车"
                contentDescription = "故事主题"
                isSaveEnabled = false
                setSingleLine()
                filters = arrayOf(InputFilter.LengthFilter(64))
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                setTextColor(color(ink))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * viewport.unit)
            }.also { input ->
                storyField = input
                custom.addView(input, match, square)
                custom.addView(label("主题会联网发送，请勿填写隐私", 12, muted, false, 2), match, wrap)
                custom.space(dp(6))
                custom.addView(chip(R.drawable.u_play, "开始讲", cream, "#645392") {
                    val brief = input.text.toString().trim()
                    if (!Mobile.validStoryTopic(brief)) {
                        input.error = "请写一个简短主题，不含联系方式或特殊符号"
                    } else {
                        hideKeyboard()
                        home.tellStory(brief)
                    }
                }, match, square)
            }
            field.post {
                if (field.isAttachedToWindow && field.requestFocus())
                    home.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0)
            }
        }, flex(square))
        card.addView(actions, match, square)
        card.addView(custom, match, wrap)
        intro.addView(card,match,wrap)
        intro.space(dp(8))
    }

    private fun show(tracks: List<Song>, emptyHint: String) {
        if (storyField != null) hideKeyboard()
        storyField = null
        intro.removeAllViews()
        val browsing = searchField == null && category in 0..2
        val selectedAlbum = if (browsing) album else null
        items = if (selectedAlbum != null) tracks.filter { it.group() == selectedAlbum } else tracks
        albums = if (browsing && selectedAlbum == null)
            tracks.distinctBy { it.group() }.filter { it.group().isNotBlank() } else emptyList()
        val cloud = browsing && category==2 && !albumsOnly && selectedAlbum==null &&
            s.access.cloud
        if (cloud) cloudShelf()
        if (browsing && !albumsOnly && albums.isNotEmpty()) albumShelf()
        when {
            cloud && !s.access.stories -> Unit
            cloud && items.isEmpty() -> {
                intro.addView(text("这里还没有故事",14,muted).apply { gravity=Gravity.CENTER },match,square)
            }
            items.isEmpty() || (showAlbums && albums.isEmpty()) -> {
                if (searchField == null) intro.addView(ImageView(home).apply {
                    setImageResource(R.drawable.art_bud)
                }, match, dp(if (small) 68 else 130))
                intro.addView(text(emptyHint, 15, muted).apply { gravity = Gravity.CENTER }, match, square)
                if (browsing) intro.addView(text("请家人添加内容", 16, cream).apply {
                    gravity = Gravity.CENTER
                    background = box(ink, 24)
                    tap(text.toString(), this@LibraryPage.parent)
                }, match, square)
            }
            !showAlbums -> {
                val bar = panel()
                val label = when {
                    searchField != null -> "搜索结果"
                    category == 3 -> "我的收藏"
                    category == RECOMMENDED -> "为你挑选"
                    category == 5 -> "当前队列"
                    selectedAlbum != null -> "专辑曲目"
                    else -> "全部" + names[category]
                }
                bar.addView(text(label, 17), flex())
                bar.addView(text("全部播放", 14, "#23745d").apply {
                    gravity = Gravity.CENTER
                    tap("全部播放") { items.firstOrNull()?.let(::start) }
                }, dp(88), match)
                intro.addView(bar, match, square)
            }
        }
        rows.notifyDataSetChanged()
    }
    private val showAlbums get() = searchField == null && albumsOnly && album == null

    private fun albumShelf() {
        val title = panel()
        title.addView(text("听个专辑", 17), flex())
        val columns = ((width - if(split) (viewport.railWidth/viewport.unit).roundToInt() else 0) / 160).coerceIn(2, 5)
        if (albums.size > columns || viewport.short) {
            title.addView(text("全部专辑  ›", 14, muted))
            title.tap("全部专辑") { albumsOnly = true; reload() }
        }
        intro.addView(title, match, square)
        if (viewport.short) return
        val cards = panel()
        val cardHeight = if (small) 82 else (height / 5).coerceIn(108, 152)
        albums.take(columns).forEachIndexed { index, song ->
            val card = panel(true)
            card.gravity = Gravity.CENTER
            card.setPadding(dp(5), dp(8), dp(5), dp(8))
            card.fill(icon(if (song.bedtime()) R.drawable.art_moon else covers[song.category]))
            card.addView(text(song.label(), if (small) 13 else 16).apply { gravity = Gravity.CENTER },
                match, dp(if (small) 24 else 32))
            card.background = box(tint(song), 20)
            card.tap(song.label()) { album = song.group(); reload() }
            cards.addView(card, flex().apply { if (index > 0) leftMargin = dp(10) })
        }
        intro.addView(cards, match, dp(cardHeight))
    }

    private fun start(item: Song) {
        hideKeyboard()
        s.play(item, remaining = items.size, subset = items, radio = category==RECOMMENDED && searchField==null)
        player()
    }

    private fun Song.bedtime() = category == 0 && ("星" in title || "睡" in scene)
    private fun tint(song: Song) = when {
        song.bedtime() -> "#ddd7ff"
        song.category == 0 -> "#ffdf84"
        song.category == 1 -> "#a8e7d1"
        else -> "#dfd1ff"
    }

    private fun updateFooter() {
        footer.removeAllViews()
        val song = s.selected
        footer.visibility = if (song == null || searchField != null) View.GONE else View.VISIBLE
        if (split) {
            rail.visibility = if (tabs.visibility==View.VISIBLE || footer.visibility==View.VISIBLE) View.VISIBLE else View.GONE
            tabScroll.visibility = if (tabs.visibility==View.VISIBLE) View.VISIBLE else View.INVISIBLE
        }
        if (footer.visibility != View.VISIBLE || song == null) return
        footer.background = box("#123f39", 22)
        footer.tap(song.title, player)
        val inset = dp(if (split) 4 else if (small) 6 else 10)
        footer.setPadding(inset, inset, inset, inset)
        if (split) {
            footer.addView(cover(song).apply { contentDescription=song.title },square,square)
            footer.addView(Space(home),flex())
        } else {
            val side = dp(if (small) 42 else 56)
            footer.addView(cover(song), side, side)
            val label = panel(true)
            label.setPadding(inset, 0, inset, 0)
            label.addView(text(song.title, 16, cream))
            label.addView(text(song.label().ifBlank { names[song.category] }, 12, "#c5dcd2", false))
            footer.addView(label, flex())
        }
        val toggle = button(if (s.canPauseTrack) R.drawable.u_pause else R.drawable.u_play,
            "播放或暂停") { s.toggle() }
        toggle.background = box("#ffda72", 30)
        footer.addView(toggle, square, square)
        footer.addView(button(R.drawable.u_next, "下一首") { s.skip(1) }.apply {
            setColorFilter(color(cream))
        }, square, square)
    }

    private inner class Row : LinearLayout(home) {
        val image = ImageView(home)
        val title = text("", 16)
        val detail = text("", 12, muted, false)
        val action = ImageView(home)
        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(if (small) 58 else 74)
            val side = dp(if (small) 42 else 54)
            addView(image, side, side)
            image.clipToOutline = true
            val label = panel(true)
            label.setPadding(dp(10), 0, dp(4), 0)
            label.addView(title)
            label.addView(detail)
            addView(label, flex(wrap))
            val inset = (square - dp(21)) / 2
            action.setPadding(inset, inset, inset, inset)
            addView(action, square, square)
        }
        fun bind(song: Song) {
            image.setImageResource(if (song.bedtime()) R.drawable.art_moon else covers[song.category])
            image.background = box(tint(song), 14)
            title.text = if (showAlbums) song.label() else song.title
            detail.text = listOf(if (showAlbums) "" else song.label(), song.artist, song.genre, song.language, song.tempo, song.scene)
                .filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { names[song.category] }
            background = if (!showAlbums && s.selected?.uri == song.uri) box("#16247954", 16) else null
            tap(title.text.toString()) {
                if (showAlbums) { album = song.group(); reload() } else start(song)
            }
            if (showAlbums) {
                action.setImageResource(R.drawable.u_right)
                action.setColorFilter(color(muted))
                action.contentDescription = null
                action.setOnClickListener(null)
                action.isClickable = false
                action.isFocusable = false
            } else {
                action.setImageResource(if (song.favorite) R.drawable.u_liked else R.drawable.u_heart)
                action.setColorFilter(color(if (song.favorite) "#e95e53" else muted))
                action.contentDescription = if (song.favorite) "取消收藏" else "收藏"
                action.tap(action.contentDescription.toString()) { action.pop(); s.toggleFavorite(song) }
            }
        }
    }
    private inner class Rows : BaseAdapter() {
        private val data get() = if (showAlbums) albums else items
        override fun getCount() = data.size
        override fun getItem(position: Int) = data[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View =
            (recycled as? Row ?: Row()).apply { bind(getItem(position)) }
    }
}
