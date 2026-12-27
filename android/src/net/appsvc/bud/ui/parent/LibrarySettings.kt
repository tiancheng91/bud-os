package net.appsvc.bud.ui.parent

import android.content.Intent
import android.net.Uri
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.catalog.CatalogTags
import net.appsvc.bud.parent.ParentTransfer
import net.appsvc.bud.playback.storyClips
import net.appsvc.bud.ui.parent.ParentPanel.Page

internal class LibrarySettings(
    home: Home,
    private val s: Session,
    private val panel: ParentPanel
) : ParentViews(home) {
    private val prefs = s.prefs

    private var transfer: ParentTransfer? = null

    fun stopTransfer() {
        transfer?.close()
        transfer = null
    }

    fun render(body: LinearLayout) = with(body) {
        note("本地曲库 · 共 ${s.allSongs.size} 首")
        card {
            item(R.drawable.u_folder, "授权芽芽总目录") { directory(9) }
            item(R.drawable.u_upload, "Wi-Fi 传歌") {
                if (s.restricted) { toast("休息时间不能传歌"); return@item }
                val tree = prefs.getString("root", null)
                if (tree == null) toast("请先授权芽芽总目录")
                else if (home.contentResolver.persistedUriPermissions.none { it.uri.toString() == tree && it.isWritePermission })
                    toast("请重新授权可写目录")
                else panel.show(Page.TRANSFER)
            }
            item(R.drawable.u_list, "重扫曲库") {
                val rootUri = prefs.getString("root", null)
                if (rootUri != null) s.scan(Uri.parse(rootUri), -1)
                else for (i in 0..2) prefs.getString("dir$i", null)?.let { s.scan(Uri.parse(it), i) }
                toast(if (s.status == "正在扫描…") s.status else "请先授权音频目录")
            }
            item(R.drawable.u_settings, "修正当前曲目标签") {
                if (s.selected == null) toast("请先选择一首音频") else panel.show(Page.TAGS)
            }
        }
        note("也可按分类单独授权。切换到单独授权会停用总目录传歌。")
        card {
            listOf("儿歌", "音乐", "故事").forEachIndexed { index, title ->
                item(R.drawable.u_music, "添加$title") { directory(index) }
            }
        }
    }

    private fun directory(index: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        if (index == 9) intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (!panel.systemRequest(10 + index) { home.startActivityForResult(intent, 10 + index) })
            toast("系统没有目录选择器")
    }

    fun tags(body: LinearLayout) = with(body) {
        val song = s.selected ?: return@with
        note(song.title)
        val names = listOf("专辑", "歌手", "风格", "语言", "类型", "人声", "节奏", "场景")
        val values = listOf(song.album, song.artist, song.genre, song.language, song.contentType, song.vocal, song.tempo, song.scene)
        val fields = names.mapIndexed { i, name -> field(name, values[i]) }
        val question = if (song.category == 2) {
            note("故事结束提问")
            val options = listOf("自动选择") + storyClips.keys
            Spinner(home).also {
                it.adapter = ArrayAdapter(home, android.R.layout.simple_spinner_dropdown_item, options)
                if (song.customQuestion) it.setSelection(options.indexOf(song.question).coerceAtLeast(0))
                put(it)
            }
        } else null
        action("保存", true) {
            val v = fields.map { it.text.toString().trim() }
            s.correct(song, CatalogTags(album = v[0], artist = v[1], genre = v[2], language = v[3],
                contentType = v[4], vocal = v[5], tempo = v[6], scene = v[7],
                question = question?.takeIf { it.selectedItemPosition > 0 }?.selectedItem?.toString().orEmpty()))
            panel.back()
        }
        action("重置标签") { s.correct(song, CatalogTags()); panel.back() }
    }

    fun transfer(body: LinearLayout) = with(body) {
        val uri = prefs.getString("root", null) ?: return@with
        val view = TransferCard(home, this, panel::back) { panel.show(Page.TRANSFER) }
        transfer = ParentTransfer(home, s, Uri.parse(uri)).also { it.open(view::render) }
    }
}
