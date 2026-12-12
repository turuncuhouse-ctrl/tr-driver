package net.neciparmagan.trdriver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import net.neciparmagan.trdriver.data.MusicApi
import net.neciparmagan.trdriver.data.SessionStore

class PlayerActivity : AppCompatActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var titleView: TextView
    private lateinit var statusView: TextView
    private lateinit var seek: SeekBar
    private lateinit var posView: TextView
    private lateinit var durView: TextView
    private lateinit var toggle: Button
    private lateinit var shuffleBtn: Button
    private lateinit var repeatBtn: Button
    private lateinit var likeBtn: Button
    private lateinit var queueView: TextView
    private var userSeeking = false

    private val tick = object : Runnable {
        override fun run() {
            refreshUi()
            handler.postDelayed(this, 500)
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        titleView = findViewById(R.id.playerTitle)
        statusView = findViewById(R.id.playerStatus)
        seek = findViewById(R.id.playerSeek)
        posView = findViewById(R.id.playerPosition)
        durView = findViewById(R.id.playerDuration)
        toggle = findViewById(R.id.btnPlayerToggle)
        shuffleBtn = findViewById(R.id.btnPlayerShuffle)
        repeatBtn = findViewById(R.id.btnPlayerRepeat)
        likeBtn = findViewById(R.id.btnPlayerLike)
        queueView = findViewById(R.id.playerQueue)

        // Single-track start (Dosyalarım, offline downloads): unchanged contract.
        val title = intent.getStringExtra(MusicService.EXTRA_TITLE).orEmpty().ifBlank {
            MusicService.currentTitle.ifBlank { "Müzik" }
        }
        val url = intent.getStringExtra(MusicService.EXTRA_URL).orEmpty()
        val token = intent.getStringExtra(MusicService.EXTRA_TOKEN).orEmpty()
        titleView.text = title
        if (url.isNotBlank() && (url != MusicService.currentUrl || !MusicService.isSessionActive)) {
            MusicService.playQueue(this, listOf(MusicTrack(title = title, url = url, token = token)), 0)
        }

        toggle.setOnClickListener { MusicService.send(this, MusicService.ACTION_TOGGLE) }
        findViewById<Button>(R.id.btnPlayerPrev).setOnClickListener { MusicService.send(this, MusicService.ACTION_PREVIOUS) }
        findViewById<Button>(R.id.btnPlayerNext).setOnClickListener { MusicService.send(this, MusicService.ACTION_NEXT) }
        shuffleBtn.setOnClickListener { MusicService.send(this, MusicService.ACTION_SHUFFLE) }
        repeatBtn.setOnClickListener { MusicService.send(this, MusicService.ACTION_REPEAT) }
        likeBtn.setOnClickListener { toggleLike() }
        queueView.setOnClickListener { showQueue() }
        findViewById<Button>(R.id.btnPlayerStop).setOnClickListener {
            MusicService.send(this, MusicService.ACTION_STOP)
            finish()
        }
        findViewById<Button>(R.id.btnPlayerClose).setOnClickListener { finish() }

        seek.isEnabled = true
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) posView.text = fmt(progress)
            }
            override fun onStartTrackingTouch(bar: SeekBar?) {
                userSeeking = true
            }
            override fun onStopTrackingTouch(bar: SeekBar?) {
                userSeeking = false
                MusicService.seek(this@PlayerActivity, (bar?.progress ?: 0).toLong())
            }
        })
        refreshUi()
    }

    private fun current(): MusicTrack? = MusicService.queue.getOrNull(MusicService.queueIndex)

    private fun toggleLike() {
        val t = current()
        if (t == null || t.path.isBlank()) {
            Toast.makeText(this, "Beğeni yalnızca Müzik kütüphanesindeki şarkılar için", Toast.LENGTH_SHORT).show()
            return
        }
        val session = SessionStore(this)
        val api = MusicApi(session)
        val like = !t.favorite
        lifecycleScope.launch {
            try {
                api.setFavorite(t.path, like)
                MusicService.markFavorite(t.path, like)
                refreshUi()
            } catch (e: Exception) {
                Toast.makeText(this@PlayerActivity, e.message ?: "Beğeni kaydedilemedi", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showQueue() {
        val q = MusicService.queue
        if (q.isEmpty()) return
        val labels = q.mapIndexed { i, t -> if (i == MusicService.queueIndex) "♪ ${t.title}" else t.title }
        AlertDialog.Builder(this)
            .setTitle("Çalma sırası (${q.size})")
            .setItems(labels.toTypedArray()) { _, which ->
                MusicService.playQueue(this, q, which)
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun fmt(ms: Int): String {
        if (ms <= 0) return "0:00"
        val sec = ms / 1000
        return "%d:%02d".format(sec / 60, sec % 60)
    }

    private fun refreshUi() {
        if (!::titleView.isInitialized) return
        if (MusicService.currentTitle.isNotBlank()) titleView.text = MusicService.currentTitle
        toggle.text = if (MusicService.isPlaying) "⏸" else "▶"
        statusView.text = when {
            !MusicService.isSessionActive -> "Durdu"
            MusicService.isPlaying -> MusicService.currentFolder.ifBlank { "Çalıyor · bildirim / kilit ekranından kontrol" }
            else -> "Duraklatıldı"
        }
        val duration = MusicService.durationMs()
        val position = MusicService.positionMs()
        if (!userSeeking) {
            seek.max = duration.coerceAtLeast(0)
            seek.progress = position.coerceIn(0, duration.coerceAtLeast(0))
            posView.text = fmt(position)
        }
        durView.text = fmt(duration)
        shuffleBtn.alpha = if (MusicService.shuffle) 1f else 0.45f
        repeatBtn.text = if (MusicService.repeatMode == RepeatMode.ONE) "🔂" else "🔁"
        repeatBtn.alpha = if (MusicService.repeatMode == RepeatMode.OFF) 0.45f else 1f
        val t = current()
        likeBtn.text = if (t?.favorite == true) "♥" else "♡"
        likeBtn.isEnabled = t?.path?.isNotBlank() == true
        val q = MusicService.queue
        queueView.text = if (q.size > 1) "Sıra: ${MusicService.queueIndex + 1} / ${q.size} · listeyi göster" else ""
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(MusicService.ACTION_STATE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        runCatching { unregisterReceiver(receiver) }
        super.onStop()
    }

    companion object {
        fun start(context: Context, title: String, url: String, token: String) {
            context.startActivity(
                Intent(context, PlayerActivity::class.java).apply {
                    putExtra(MusicService.EXTRA_TITLE, title)
                    putExtra(MusicService.EXTRA_URL, url)
                    putExtra(MusicService.EXTRA_TOKEN, token)
                },
            )
        }
    }
}
