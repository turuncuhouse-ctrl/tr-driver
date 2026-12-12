package net.neciparmagan.trdriver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import java.util.concurrent.atomic.AtomicBoolean

/** One playable item: a stream URL (with the device token) or a local URI. */
data class MusicTrack(
    val title: String,
    val url: String,
    val token: String = "",
    /** Shared-space path when the track comes from the music library; empty otherwise. */
    val path: String = "",
    val folder: String = "",
    val favorite: Boolean = false,
)

enum class RepeatMode { OFF, ALL, ONE }

/**
 * Foreground music player with lock-screen / notification / Bluetooth
 * controls. Plays a queue of tracks (stream URLs with an Authorization header
 * or local URIs) with previous/next, shuffle and repeat.
 *
 * LocalTel calls pause it with ACTION_PAUSE (see CallAudioController); that
 * contract is unchanged.
 */
class MusicService : Service(), MediaPlayer.OnPreparedListener, MediaPlayer.OnCompletionListener,
    MediaPlayer.OnErrorListener {

    private var player: MediaPlayer? = null
    private var session: MediaSessionCompat? = null
    private val preparing = AtomicBoolean(false)
    private var consecutiveErrors = 0

    private val current: MusicTrack? get() = queue.getOrNull(queueIndex)

    private fun publishNowPlaying(playing: Boolean) {
        val t = current
        currentTitle = t?.title.orEmpty()
        currentUrl = t?.url.orEmpty()
        currentToken = t?.token.orEmpty()
        currentPath = t?.path.orEmpty()
        currentFolder = t?.folder.orEmpty()
        isPlaying = playing
        isSessionActive = t != null
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        ensureChannel()
        ensureSession()
    }

    private fun ensureSession(): MediaSessionCompat {
        session?.let { return it }
        return MediaSessionCompat(this, "TRDriverMusic").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = resume()
                override fun onPause() = pause()
                override fun onStop() = stopAll()
                override fun onSkipToNext() = skip(1, userAction = true)
                override fun onSkipToPrevious() = previous()
                override fun onSeekTo(pos: Long) = seekTo(pos)
            })
            isActive = true
            session = this
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAll()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_TOGGLE -> if (player?.isPlaying == true) pause() else resume()
            ACTION_NEXT -> skip(1, userAction = true)
            ACTION_PREVIOUS -> previous()
            ACTION_SEEK -> seekTo(intent.getLongExtra(EXTRA_POSITION, 0L))
            ACTION_SHUFFLE -> toggleShuffle()
            ACTION_REPEAT -> cycleRepeat()
            ACTION_PLAY -> {
                // Single track (files, offline downloads): a queue of one.
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                val title = intent.getStringExtra(EXTRA_TITLE)?.ifBlank { "TR Driver" } ?: "TR Driver"
                val token = intent.getStringExtra(EXTRA_TOKEN).orEmpty()
                setQueue(listOf(MusicTrack(title = title, url = url, token = token)), 0)
                startCurrent()
            }
            ACTION_PLAY_QUEUE -> {
                val tracks = pendingQueue
                val start = pendingStart
                pendingQueue = emptyList()
                if (tracks.isEmpty()) {
                    stopAll()
                    return START_NOT_STICKY
                }
                setQueue(tracks, start)
                startCurrent()
            }
            ACTION_ENQUEUE -> {
                val tracks = pendingQueue
                pendingQueue = emptyList()
                if (queue.isEmpty()) {
                    setQueue(tracks, 0)
                    startCurrent()
                } else {
                    queue = queue + tracks
                    broadcast(ACTION_STATE)
                }
            }
            else -> {
                // Restarted by the system: nothing to resume without a queue.
                if (queue.isEmpty()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        return START_STICKY
    }

    private fun setQueue(tracks: List<MusicTrack>, start: Int) {
        queue = tracks
        queueIndex = start.coerceIn(0, (tracks.size - 1).coerceAtLeast(0))
        consecutiveErrors = 0
    }

    private fun startCurrent() {
        val t = current
        if (t == null || t.url.isBlank()) {
            stopAll()
            return
        }
        publishNowPlaying(playing = false)
        startForeground(NOTIF_ID, buildNotification(playing = false, text = "Hazırlanıyor…"))
        startStream(t)
        broadcast(ACTION_STATE)
    }

    private fun startStream(track: MusicTrack) {
        ensureSession()
        preparing.set(true)
        runCatching {
            player?.reset()
            player?.release()
        }
        player = null
        try {
            player = MediaPlayer().apply {
                setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                setOnPreparedListener(this@MusicService)
                setOnCompletionListener(this@MusicService)
                setOnErrorListener(this@MusicService)
                val headers = if (track.token.isNotBlank()) {
                    mapOf("Authorization" to "Bearer ${track.token}")
                } else {
                    emptyMap()
                }
                setDataSource(applicationContext, Uri.parse(track.url), headers)
                prepareAsync()
            }
        } catch (e: Exception) {
            preparing.set(false)
            onError(player, -1, 0)
        }
    }

    override fun onPrepared(mp: MediaPlayer?) {
        preparing.set(false)
        consecutiveErrors = 0
        mp?.start()
        val t = current
        session?.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, t?.title ?: "TR Driver")
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, t?.folder?.ifBlank { null } ?: "TR Driver")
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "TR Driver Müzik")
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, mp?.duration?.toLong() ?: 0L)
                .build(),
        )
        publishNowPlaying(playing = true)
        updateState()
        notifyPlaying()
        broadcast(ACTION_STATE)
    }

    override fun onCompletion(mp: MediaPlayer?) {
        if (preparing.get()) return
        if (repeatMode == RepeatMode.ONE) {
            runCatching {
                mp?.seekTo(0)
                mp?.start()
            }
            return
        }
        skip(1, userAction = false)
    }

    override fun onError(mp: MediaPlayer?, what: Int, extra: Int): Boolean {
        preparing.set(false)
        consecutiveErrors++
        // Skip a broken track, but never loop forever over a broken queue.
        if (queue.size > 1 && consecutiveErrors < queue.size && consecutiveErrors < 5) {
            skip(1, userAction = false)
            return true
        }
        runCatching { player?.release() }
        player = null
        isPlaying = false
        isSessionActive = false
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        stopForeground(STOP_FOREGROUND_REMOVE)
        nm.notify(NOTIF_ID, buildNotification(playing = false, text = "Çalınamadı ($what/$extra)"))
        stopSelf()
        broadcast(ACTION_STATE)
        return true
    }

    /** Moves by [delta] in the queue. At the end, repeat ALL wraps; otherwise playback stops. */
    private fun skip(delta: Int, userAction: Boolean) {
        if (queue.isEmpty()) return
        var next = queueIndex + delta
        if (next >= queue.size) {
            if (repeatMode == RepeatMode.ALL || (userAction && queue.size > 1)) {
                next = 0
            } else {
                // End of the queue: stop like a finished single track did before.
                updateState(PlaybackStateCompat.STATE_STOPPED)
                stopAll()
                return
            }
        }
        if (next < 0) next = if (repeatMode == RepeatMode.ALL) queue.size - 1 else 0
        queueIndex = next
        startCurrent()
    }

    private fun previous() {
        val pos = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)
        if (pos > 3000 || queueIndex == 0 && repeatMode != RepeatMode.ALL) {
            seekTo(0)
            return
        }
        skip(-1, userAction = true)
    }

    private fun seekTo(pos: Long) {
        runCatching { player?.seekTo(pos.toInt()) }
        updateState()
        broadcast(ACTION_STATE)
    }

    private fun toggleShuffle() {
        shuffle = !shuffle
        if (shuffle && queue.size > 1) {
            val now = current
            val rest = queue.filterIndexed { i, _ -> i != queueIndex }.shuffled()
            queue = listOfNotNull(now) + rest
            queueIndex = 0
        }
        broadcast(ACTION_STATE)
    }

    private fun cycleRepeat() {
        repeatMode = when (repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        broadcast(ACTION_STATE)
    }

    private fun pause() {
        runCatching { if (player?.isPlaying == true) player?.pause() }
        if (current != null) publishNowPlaying(playing = false)
        updateState()
        if (current != null) notifyPlaying()
        broadcast(ACTION_STATE)
    }

    private fun resume() {
        val p = player
        if (p == null) {
            if (current != null) startCurrent()
            return
        }
        if (preparing.get()) return
        runCatching { p.start() }
        publishNowPlaying(playing = true)
        updateState()
        notifyPlaying()
        broadcast(ACTION_STATE)
    }

    private fun stopAll() {
        preparing.set(false)
        runCatching {
            player?.stop()
            player?.release()
        }
        player = null
        session?.isActive = false
        session?.release()
        session = null
        queue = emptyList()
        queueIndex = 0
        isPlaying = false
        isSessionActive = false
        currentTitle = ""
        currentPath = ""
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        broadcast(ACTION_STATE)
    }

    private fun updateState(forced: Int? = null) {
        val p = player
        val state = forced ?: when {
            preparing.get() -> PlaybackStateCompat.STATE_BUFFERING
            p == null -> PlaybackStateCompat.STATE_STOPPED
            runCatching { p.isPlaying }.getOrDefault(false) -> PlaybackStateCompat.STATE_PLAYING
            else -> PlaybackStateCompat.STATE_PAUSED
        }
        val pos = runCatching { p?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
        session?.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or
                        PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or
                        PlaybackStateCompat.ACTION_STOP or
                        PlaybackStateCompat.ACTION_SEEK_TO or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS,
                )
                .setState(state, pos, if (state == PlaybackStateCompat.STATE_PLAYING) 1f else 0f)
                .build(),
        )
    }

    private fun notifyPlaying() {
        val playing = runCatching { player?.isPlaying == true }.getOrDefault(false)
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(playing, current?.title ?: "TR Driver"))
    }

    private fun serviceIntent(action: String, code: Int): PendingIntent = PendingIntent.getService(
        this,
        code,
        Intent(this, MusicService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun buildNotification(playing: Boolean, text: String): Notification {
        val openPlayer = PendingIntent.getActivity(
            this,
            0,
            Intent(this, PlayerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val t = current
        val mediaSession = session
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(t?.title ?: "TR Driver")
            .setContentText(if (playing) (t?.folder?.ifBlank { null } ?: "Çalıyor") else text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(openPlayer)
            .setOngoing(playing)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(android.R.drawable.ic_media_previous, "Önceki", serviceIntent(ACTION_PREVIOUS, 3))
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Duraklat" else "Çal",
                serviceIntent(ACTION_TOGGLE, 2),
            )
            .addAction(android.R.drawable.ic_media_next, "Sonraki", serviceIntent(ACTION_NEXT, 4))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Durdur", serviceIntent(ACTION_STOP, 1))
        if (mediaSession != null) {
            builder.setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2),
            )
        }
        return builder.build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "TR Driver Müzik", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Müzik çalma ve kilit ekranı kontrolleri"
                    setShowBadge(false)
                },
            )
        }
    }

    private fun broadcast(action: String) {
        sendBroadcast(Intent(action).setPackage(packageName))
    }

    override fun onDestroy() {
        runCatching {
            player?.release()
            session?.release()
        }
        player = null
        session = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_PLAY = "net.neciparmagan.trdriver.PLAY"
        const val ACTION_PLAY_QUEUE = "net.neciparmagan.trdriver.PLAY_QUEUE"
        const val ACTION_ENQUEUE = "net.neciparmagan.trdriver.ENQUEUE"
        const val ACTION_STOP = "net.neciparmagan.trdriver.STOP"
        const val ACTION_PAUSE = "net.neciparmagan.trdriver.PAUSE"
        const val ACTION_RESUME = "net.neciparmagan.trdriver.RESUME"
        const val ACTION_TOGGLE = "net.neciparmagan.trdriver.TOGGLE"
        const val ACTION_NEXT = "net.neciparmagan.trdriver.NEXT"
        const val ACTION_PREVIOUS = "net.neciparmagan.trdriver.PREVIOUS"
        const val ACTION_SEEK = "net.neciparmagan.trdriver.SEEK"
        const val ACTION_SHUFFLE = "net.neciparmagan.trdriver.SHUFFLE"
        const val ACTION_REPEAT = "net.neciparmagan.trdriver.REPEAT"
        const val ACTION_STATE = "net.neciparmagan.trdriver.MUSIC_STATE"
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_POSITION = "position"
        private const val NOTIF_ID = 42
        private const val CHANNEL_ID = "trdriver_music"

        @Volatile
        private var instance: MusicService? = null

        /** Queue handed over with ACTION_PLAY_QUEUE / ACTION_ENQUEUE (too large for an Intent). */
        @Volatile
        private var pendingQueue: List<MusicTrack> = emptyList()

        @Volatile
        private var pendingStart: Int = 0

        @Volatile
        var queue: List<MusicTrack> = emptyList()
            private set

        @Volatile
        var queueIndex: Int = 0
            private set

        @Volatile
        var shuffle: Boolean = false
            private set

        @Volatile
        var repeatMode: RepeatMode = RepeatMode.OFF
            private set

        @Volatile
        var currentTitle: String = ""

        @Volatile
        var currentUrl: String = ""

        @Volatile
        var currentToken: String = ""

        @Volatile
        var currentPath: String = ""

        @Volatile
        var currentFolder: String = ""

        @Volatile
        var isPlaying: Boolean = false

        @Volatile
        var isSessionActive: Boolean = false

        fun positionMs(): Int = instance?.let { s -> runCatching { s.player?.currentPosition ?: 0 }.getOrDefault(0) } ?: 0

        fun durationMs(): Int = instance?.let { s ->
            if (s.preparing.get()) 0 else runCatching { s.player?.duration ?: 0 }.getOrDefault(0)
        } ?: 0

        /** Starts [tracks] from [start] in the foreground player. */
        fun playQueue(context: Context, tracks: List<MusicTrack>, start: Int = 0, shuffled: Boolean = false) {
            if (tracks.isEmpty()) return
            var list = tracks
            var at = start.coerceIn(0, tracks.size - 1)
            if (shuffled && tracks.size > 1) {
                val first = tracks[at]
                list = listOf(first) + tracks.filterIndexed { i, _ -> i != at }.shuffled()
                at = 0
                shuffle = true
            }
            pendingQueue = list
            pendingStart = at
            ContextCompat.startForegroundService(
                context,
                Intent(context, MusicService::class.java).setAction(ACTION_PLAY_QUEUE),
            )
        }

        /** Adds [tracks] to the end of the queue (starts playing when idle). */
        fun enqueue(context: Context, tracks: List<MusicTrack>) {
            if (tracks.isEmpty()) return
            pendingQueue = tracks
            ContextCompat.startForegroundService(
                context,
                Intent(context, MusicService::class.java).setAction(ACTION_ENQUEUE),
            )
        }

        fun send(context: Context, action: String) {
            runCatching { context.startService(Intent(context, MusicService::class.java).setAction(action)) }
        }

        fun seek(context: Context, positionMs: Long) {
            runCatching {
                context.startService(
                    Intent(context, MusicService::class.java).setAction(ACTION_SEEK).putExtra(EXTRA_POSITION, positionMs),
                )
            }
        }

        /** Marks the current queue entries for [path] as liked or not. */
        fun markFavorite(path: String, favorite: Boolean) {
            queue = queue.map { if (it.path == path) it.copy(favorite = favorite) else it }
        }
    }
}
