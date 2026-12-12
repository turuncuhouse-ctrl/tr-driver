package net.neciparmagan.trdriver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.launch
import net.neciparmagan.trdriver.data.MusicApi
import net.neciparmagan.trdriver.data.MusicFolderDto
import net.neciparmagan.trdriver.data.MusicPlaylistDto
import net.neciparmagan.trdriver.data.MusicTrackDto
import net.neciparmagan.trdriver.data.SessionStore

/**
 * Music library over the shared folder: folders, liked songs and playlists,
 * streamed by MusicService (no download first).
 */
class MusicActivity : AppCompatActivity() {
    private lateinit var api: MusicApi
    private lateinit var tabs: TabLayout
    private lateinit var search: EditText
    private lateinit var pathView: TextView
    private lateinit var actions: LinearLayout
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var list: ListView
    private lateinit var miniTitle: TextView
    private lateinit var miniToggle: Button
    private lateinit var mini: LinearLayout
    private lateinit var adapter: RowAdapter

    private var tab = TAB_FOLDERS
    private var path = ""
    private var openPlaylist: MusicPlaylistDto? = null
    private var tracks: List<MusicTrackDto> = emptyList()

    private sealed class Row {
        data class FolderRow(val folder: MusicFolderDto) : Row()
        data class TrackRow(val track: MusicTrackDto, val index: Int, val itemId: Long = 0) : Row()
        data class PlaylistRow(val playlist: MusicPlaylistDto) : Row()
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = refreshMini()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val session = SessionStore(this)
        if (!session.isLoggedIn) {
            Toast.makeText(this, "Önce giriş yapın", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        api = MusicApi(session)
        setContentView(buildUi())
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(t: TabLayout.Tab) {
                tab = t.position
                openPlaylist = null
                reload()
            }
            override fun onTabUnselected(t: TabLayout.Tab) = Unit
            override fun onTabReselected(t: TabLayout.Tab) {
                if (tab == TAB_FOLDERS) path = ""
                openPlaylist = null
                reload()
            }
        })
        reload()
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B1220"))
        }
        root.addView(TextView(this).apply {
            text = "Müzik"
            setTextColor(Color.WHITE)
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(14), dp(16), dp(4))
        })
        tabs = TabLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B1220"))
            setTabTextColors(Color.parseColor("#8BA3C7"), Color.parseColor("#1DB954"))
            setSelectedTabIndicatorColor(Color.parseColor("#1DB954"))
            tabMode = TabLayout.MODE_FIXED
            addTab(newTab().setText("Klasörler"))
            addTab(newTab().setText("Beğendiklerim"))
            addTab(newTab().setText("Listelerim"))
        }
        root.addView(tabs)
        search = EditText(this).apply {
            hint = "Şarkı veya klasör ara"
            setHintTextColor(Color.parseColor("#8BA3C7"))
            setTextColor(Color.WHITE)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ ->
                if (tab != TAB_FOLDERS) tabs.getTabAt(TAB_FOLDERS)?.select() else reload()
                true
            }
        }
        root.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(12), dp(4), dp(12), 0)
        })
        pathView = TextView(this).apply {
            setTextColor(Color.parseColor("#8BA3C7"))
            setPadding(dp(16), dp(4), dp(16), dp(4))
            setOnClickListener {
                if (tab == TAB_FOLDERS && path.isNotEmpty()) {
                    path = path.substringBeforeLast('/', "")
                    reload()
                }
            }
        }
        root.addView(pathView)
        actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        root.addView(actions)
        progress = ProgressBar(this).apply { visibility = View.GONE }
        root.addView(progress)
        status = TextView(this).apply {
            setTextColor(Color.parseColor("#8BA3C7"))
            setPadding(dp(16), dp(8), dp(16), dp(8))
            visibility = View.GONE
        }
        root.addView(status)
        adapter = RowAdapter()
        list = ListView(this).apply {
            this.adapter = this@MusicActivity.adapter
            divider = null
            setOnItemClickListener { _, _, position, _ -> onRowClick(this@MusicActivity.adapter.getItem(position)) }
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        mini = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#121212"))
            setPadding(dp(10), dp(6), dp(6), dp(6))
            setOnClickListener { startActivity(Intent(this@MusicActivity, PlayerActivity::class.java)) }
        }
        miniTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.DEFAULT_BOLD
        }
        mini.addView(miniTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        mini.addView(smallButton("⏮") { MusicService.send(this, MusicService.ACTION_PREVIOUS) })
        miniToggle = smallButton("▶") { MusicService.send(this, MusicService.ACTION_TOGGLE) }
        mini.addView(miniToggle)
        mini.addView(smallButton("⏭") { MusicService.send(this, MusicService.ACTION_NEXT) })
        root.addView(mini)
        return root
    }

    private fun smallButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        minWidth = 0
        minimumWidth = 0
        setOnClickListener { onClick() }
    }

    private fun actionButton(label: String, onClick: () -> Unit) {
        actions.addView(Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun showStatus(text: String?) {
        status.text = text.orEmpty()
        status.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun launchTask(block: suspend () -> Unit) {
        lifecycleScope.launch {
            progress.visibility = View.VISIBLE
            try {
                block()
            } catch (e: Exception) {
                showStatus(e.message ?: "İşlem başarısız")
            } finally {
                progress.visibility = View.GONE
            }
        }
    }

    private fun playAll(shuffled: Boolean, start: Int = 0) {
        val playable = tracks.filter { !it.missing }
        if (playable.isEmpty()) return
        val at = if (shuffled) playable.indices.random() else start.coerceIn(0, playable.size - 1)
        MusicService.playQueue(this, playable.map { api.toTrack(it) }, at, shuffled)
    }

    private fun reload() {
        actions.removeAllViews()
        showStatus(null)
        when (tab) {
            TAB_FOLDERS -> loadFolders()
            TAB_FAVORITES -> loadFavorites()
            else -> openPlaylist?.let { loadPlaylist(it) } ?: loadPlaylists()
        }
    }

    private fun trackRows(items: List<MusicTrackDto>, itemIds: List<Long> = emptyList()): List<Row> =
        items.mapIndexed { i, t -> Row.TrackRow(t, i, itemIds.getOrElse(i) { 0L }) }

    private fun loadFolders() {
        val query = search.text?.toString().orEmpty().trim()
        pathView.text = if (query.isNotEmpty()) "Arama: $query" else if (path.isEmpty()) "Ortak Paylaşım" else "← Ortak Paylaşım/$path"
        actionButton("▶ Tümünü çal") { playAll(false) }
        actionButton("🔀 Karışık") { playAll(true) }
        actionButton("＋ Listeye") { if (tracks.isNotEmpty()) choosePlaylist(tracks.filter { !it.missing }) }
        launchTask {
            val lib = api.library(path, recursive = false, query = query)
            tracks = lib.tracks.orEmpty()
            val rows = lib.folders.orEmpty().map { Row.FolderRow(it) } + trackRows(tracks)
            adapter.set(rows)
            showStatus(if (rows.isEmpty()) "Burada müzik yok." else if (lib.truncated) "Liste çok uzun; ilk sonuçlar gösteriliyor." else null)
        }
    }

    private fun loadFavorites() {
        pathView.text = "Beğendiğiniz şarkılar"
        actionButton("▶ Tümünü çal") { playAll(false) }
        actionButton("🔀 Karışık") { playAll(true) }
        launchTask {
            tracks = api.favorites()
            adapter.set(trackRows(tracks))
            showStatus(if (tracks.isEmpty()) "Henüz beğendiğiniz şarkı yok. Şarkıların yanındaki ♡ ile ekleyin." else null)
        }
    }

    private fun loadPlaylists() {
        pathView.text = "Çalma listeleriniz"
        actionButton("＋ Yeni liste") { promptName("Yeni çalma listesi", "") { name -> launchTask { api.createPlaylist(name); reload() } } }
        launchTask {
            tracks = emptyList()
            val lists = api.playlists()
            adapter.set(lists.map { Row.PlaylistRow(it) })
            showStatus(if (lists.isEmpty()) "Henüz çalma listeniz yok." else null)
        }
    }

    private fun loadPlaylist(p: MusicPlaylistDto) {
        pathView.text = "← ${p.name}"
        pathView.setOnClickListener {
            if (tab == TAB_PLAYLISTS && openPlaylist != null) {
                openPlaylist = null
                reload()
            } else if (tab == TAB_FOLDERS && path.isNotEmpty()) {
                path = path.substringBeforeLast('/', "")
                reload()
            }
        }
        actionButton("▶ Çal") { playAll(false) }
        actionButton("🔀 Karışık") { playAll(true) }
        actionButton("⋯") { playlistMenu(p) }
        launchTask {
            val detail = api.playlist(p.id)
            val items = detail.items.orEmpty()
            tracks = items.map { it.track }
            adapter.set(trackRows(tracks, items.map { it.id }))
            showStatus(if (items.isEmpty()) "Liste boş. Klasörlerden ＋ ile şarkı ekleyin." else null)
        }
    }

    private fun playlistMenu(p: MusicPlaylistDto) {
        AlertDialog.Builder(this)
            .setTitle(p.name)
            .setItems(arrayOf("Yeniden adlandır", "Listeyi sil")) { _, which ->
                when (which) {
                    0 -> promptName("Yeni ad", p.name) { name ->
                        launchTask {
                            api.renamePlaylist(p.id, name)
                            openPlaylist = p.copy(name = name)
                            reload()
                        }
                    }
                    else -> AlertDialog.Builder(this)
                        .setMessage("\"${p.name}\" silinsin mi?")
                        .setPositiveButton("Sil") { _, _ ->
                            launchTask {
                                api.deletePlaylist(p.id)
                                openPlaylist = null
                                reload()
                            }
                        }
                        .setNegativeButton("İptal", null)
                        .show()
                }
            }
            .show()
    }

    private fun promptName(title: String, initial: String, onName: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial)
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("Kaydet") { _, _ ->
                val name = input.text?.toString().orEmpty().trim()
                if (name.isNotEmpty()) onName(name)
            }
            .setNegativeButton("İptal", null)
            .show()
    }

    private fun choosePlaylist(items: List<MusicTrackDto>) {
        if (items.isEmpty()) return
        launchTask {
            val lists = api.playlists()
            val labels = lists.map { "${it.name} (${it.itemCount})" } + "＋ Yeni çalma listesi"
            AlertDialog.Builder(this)
                .setTitle("Çalma listesine ekle (${items.size} parça)")
                .setItems(labels.toTypedArray()) { _, which ->
                    val paths = items.map { it.path }
                    if (which < lists.size) {
                        addTo(lists[which], paths)
                    } else {
                        promptName("Yeni çalma listesi", "") { name ->
                            launchTask { addTo(api.createPlaylist(name), paths) }
                        }
                    }
                }
                .setNegativeButton("İptal", null)
                .show()
        }
    }

    private fun addTo(p: MusicPlaylistDto, paths: List<String>) = launchTask {
        val res = api.addToPlaylist(p.id, paths)
        Toast.makeText(this, "\"${p.name}\" listesine ${res.added} parça eklendi", Toast.LENGTH_SHORT).show()
    }

    private fun onRowClick(row: Row?) {
        when (row) {
            is Row.FolderRow -> {
                search.setText("")
                path = row.folder.path
                reload()
            }
            is Row.TrackRow -> if (!row.track.missing) {
                val playable = tracks.filter { !it.missing }
                val at = playable.indexOfFirst { it.path == row.track.path }.coerceAtLeast(0)
                MusicService.playQueue(this, playable.map { api.toTrack(it) }, at)
            }
            is Row.PlaylistRow -> {
                openPlaylist = row.playlist
                reload()
            }
            null -> Unit
        }
    }

    private fun toggleLike(t: MusicTrackDto) = launchTask {
        api.setFavorite(t.path, !t.isFavorite)
        MusicService.markFavorite(t.path, !t.isFavorite)
        tracks = tracks.map { if (it.path == t.path) it.copy(isFavorite = !t.isFavorite) else it }
        if (tab == TAB_FAVORITES) reload() else adapter.updateTracks(tracks)
    }

    private fun trackMenu(anchor: View, row: Row.TrackRow) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "Çalma listesine ekle")
            menu.add(0, 2, 1, "Sıraya ekle")
            if (row.itemId > 0 && openPlaylist != null) menu.add(0, 3, 2, "Listeden çıkar")
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> choosePlaylist(listOf(row.track))
                    2 -> {
                        MusicService.enqueue(this@MusicActivity, listOf(api.toTrack(row.track)))
                        Toast.makeText(this@MusicActivity, "Sıraya eklendi", Toast.LENGTH_SHORT).show()
                    }
                    3 -> openPlaylist?.let { p -> launchTask { api.removeFromPlaylist(p.id, row.itemId); reload() } }
                }
                true
            }
            show()
        }
    }

    private inner class RowAdapter : ArrayAdapter<Row>(this@MusicActivity, 0) {
        fun set(rows: List<Row>) {
            clear()
            addAll(rows)
        }

        fun updateTracks(updated: List<MusicTrackDto>) {
            val byPath = updated.associateBy { it.path }
            val rows = (0 until count).mapNotNull { getItem(it) }.map { r ->
                if (r is Row.TrackRow) r.copy(track = byPath[r.track.path] ?: r.track) else r
            }
            set(rows)
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = getItem(position)
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(8), dp(4), dp(8))
            }
            val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val title = TextView(context).apply {
                setTextColor(Color.WHITE)
                textSize = 15f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val sub = TextView(context).apply {
                setTextColor(Color.parseColor("#8BA3C7"))
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            texts.addView(title)
            texts.addView(sub)
            line.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            when (row) {
                is Row.FolderRow -> {
                    title.text = "📁 ${row.folder.name}"
                    sub.text = if (row.folder.trackCount > 0) "${row.folder.trackCount} şarkı" else "Klasör"
                }
                is Row.PlaylistRow -> {
                    title.text = "🎵 ${row.playlist.name}"
                    sub.text = "${row.playlist.itemCount} parça"
                }
                is Row.TrackRow -> {
                    val t = row.track
                    val playingNow = t.path.isNotEmpty() && t.path == MusicService.currentPath
                    title.text = if (playingNow) "♪ ${t.title}" else t.title
                    title.setTextColor(if (playingNow) Color.parseColor("#1DB954") else Color.WHITE)
                    sub.text = if (t.missing) "Dosya taşınmış veya silinmiş" else t.folder.ifBlank { "/" }
                    line.alpha = if (t.missing) 0.5f else 1f
                    line.addView(Button(context).apply {
                        text = if (t.isFavorite) "♥" else "♡"
                        setTextColor(if (t.isFavorite) Color.parseColor("#1DB954") else Color.WHITE)
                        minWidth = 0
                        minimumWidth = 0
                        background = null
                        isFocusable = false
                        setOnClickListener { toggleLike(t) }
                    })
                    line.addView(Button(context).apply {
                        text = "⋮"
                        setTextColor(Color.WHITE)
                        minWidth = 0
                        minimumWidth = 0
                        background = null
                        isFocusable = false
                        isEnabled = !t.missing || row.itemId > 0
                        setOnClickListener { trackMenu(it, row) }
                    })
                }
                null -> Unit
            }
            return line
        }
    }

    private fun refreshMini() {
        if (!::mini.isInitialized) return
        if (MusicService.isSessionActive && MusicService.currentTitle.isNotBlank()) {
            mini.visibility = View.VISIBLE
            miniTitle.text = MusicService.currentTitle
            miniToggle.text = if (MusicService.isPlaying) "⏸" else "▶"
        } else {
            mini.visibility = View.GONE
        }
        adapter.notifyDataSetChanged()
    }

    override fun onStart() {
        super.onStart()
        if (!::adapter.isInitialized) return
        val filter = IntentFilter(MusicService.ACTION_STATE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
        refreshMini()
    }

    override fun onStop() {
        runCatching { unregisterReceiver(receiver) }
        super.onStop()
    }

    companion object {
        private const val TAB_FOLDERS = 0
        private const val TAB_FAVORITES = 1
        private const val TAB_PLAYLISTS = 2
    }
}
