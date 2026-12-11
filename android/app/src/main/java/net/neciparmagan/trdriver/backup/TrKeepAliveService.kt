package net.neciparmagan.trdriver.backup

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Telephony
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.neciparmagan.trdriver.data.CommsAccess
import net.neciparmagan.trdriver.data.SessionStore
import net.neciparmagan.trdriver.data.UploadNetworkGate
import net.neciparmagan.trdriver.widget.BackupStatusWidget

/**
 * Persistent, user-visible foreground service that OWNS Wi-Fi gallery backup.
 *
 * This is the only reliable way on Android 12+ / HyperOS to keep a backup loop
 * alive while the app is in the background. It holds:
 *  - a ConnectivityManager callback (survives as long as the process),
 *  - a MediaStore ContentObserver (new photo/video => immediate backup),
 *  - a conflated wake channel fed by every BackupController trigger,
 *  - a 15-minute watchdog tick so a stalled loop always re-arms itself.
 *
 * Idle state does NOT poll: the loop suspends on the wake channel. A partial
 * wake lock is held only while a batch is uploading.
 */
class TrKeepAliveService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var loop: Job? = null
    private var commsLoop: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var mediaObserver: ContentObserver? = null
    private var commsObserver: ContentObserver? = null
    private val commsObservedUris = mutableSetOf<android.net.Uri>()
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRequested = true
            loop?.cancel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        stopRequested = false
        BackupNotifications.ensureKeepAliveChannel(this)
        val started = try {
            val n = BackupNotifications.buildKeepAlive(this, "Arka planda çalışıyor")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    BackupNotifications.KEEPALIVE_NOTIFICATION_ID,
                    n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(BackupNotifications.KEEPALIVE_NOTIFICATION_ID, n)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "startForeground failed: ${e.message}")
            false
        }
        if (!started) {
            // Android 12+ background FGS restriction: let WorkManager handle the batch.
            // Contacts / SMS / calls must not wait for the Wi-Fi-only media worker.
            BackupController.scheduleContinue(this, 15L)
            BackupController.schedulePersonalNow(this)
            stopRequested = true
            stopSelf()
            return START_NOT_STICKY
        }

        running = true
        registerNetworkCallback()
        registerMediaObserver()
        registerCommsObserver()
        if (loop?.isActive != true) {
            loop = scope.launch {
                supervise(isStopped = { !isActive })
            }
        }
        if (commsLoop?.isActive != true) {
            commsLoop = scope.launch {
                superviseComms(isStopped = { !isActive })
            }
        }
        BackupController.requestKick()
        return START_STICKY
    }

    private suspend fun supervise(isStopped: () -> Boolean) {
        val app = applicationContext
        var cycles = 0
        while (!isStopped()) {
            val session = SessionStore(app)
            if (!session.isLoggedIn || !session.anyBackupEnabled()) {
                Log.i(TAG, "backup disabled — stopping keep-alive")
                stopRequested = true
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }

            checkStalled(app, session)
            registerCommsObserver()

            if (!UploadNetworkGate.isWifi(app)) {
                // Only media waits for Wi-Fi; contacts/SMS/calls run in superviseComms().
                notify(
                    if (session.galleryBackupEnabled) {
                        "Medya Wi‑Fi bekliyor · rehber/SMS/arama her ağda"
                    } else {
                        "Rehber/SMS/arama yedeği hazır"
                    },
                )
                // Wake immediately when Wi-Fi returns, or after the watchdog timeout.
                BackupController.awaitWake(WATCHDOG_MS)
                continue
            }

            notify("Yedek denetleniyor…")
            var batches = 0
            while (!isStopped() && batches < MAX_BATCHES_PER_CYCLE) {
                batches++
                val result = try {
                    acquireWakeLock()
                    GalleryBackupEngine.runBatch(
                        context = app,
                        isStopped = isStopped,
                        onNotification = { text -> notify(text) },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "batch failed: ${e.message}")
                    break
                } finally {
                    releaseWakeLock()
                }
                session.lastBackupHeartbeatAt = System.currentTimeMillis()
                if (!result.scheduleContinue || !result.morePending) break
                delay(
                    (result.continueDelaySec.coerceIn(2L, 60L) * 1000L).coerceAtLeast(2_000L),
                )
            }

            cycles++
            if (cycles % VERIFY_EVERY_CYCLES == 0) {
                BackupVerifier.verifyIfDue(app)
            }
            BackupStatusWidget.refreshAll(app)
            notify("Yedek güncel · Wi‑Fi izleniyor")
            // Idle: new media, Wi-Fi change, manual kick, or watchdog. No busy polling.
            BackupController.awaitWake(WATCHDOG_MS)
            BackupController.ensure(app) // re-arm WorkManager after every cycle
        }
    }

    /**
     * Contacts / SMS / call log / app usage (0.16.2): own loop, any network,
     * silent (no notification per run). A provider change wakes it within a
     * few seconds; the watchdog covers missed observer callbacks.
     */
    private suspend fun superviseComms(isStopped: () -> Boolean) {
        val app = applicationContext
        while (!isStopped()) {
            val session = SessionStore(app)
            if (!session.isLoggedIn || !session.anyCommsBackupEnabled()) {
                PersonalBackupTrigger.await(WATCHDOG_MS)
                continue
            }
            registerCommsObserver()
            if (!UploadNetworkGate.hasInternet(app)) {
                // The network callback wakes us as soon as any network returns.
                PersonalBackupTrigger.await(WATCHDOG_MS)
                continue
            }
            // Coalesce bursts: a multi-part SMS or one contact edit fires many changes.
            delay(COMMS_DEBOUNCE_MS)
            val result = try {
                acquireCommsWakeLock()
                PersonalBackupEngine.runBatch(app, isStopped)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "comms backup failed: " + e.javaClass.simpleName)
                null
            } finally {
                releaseCommsWakeLock()
            }
            if (result != null) {
                session.lastBackupHeartbeatAt = System.currentTimeMillis()
                if (result.sentItems > 0 || result.deletedItems > 0) {
                    BackupStatusWidget.refreshAll(app)
                }
            }
            val wait = when {
                result == null -> COMMS_RETRY_MS
                !result.morePending -> WATCHDOG_MS
                result.sentItems > 0 -> CONTINUE_SOON_MS // more chunks of a large book
                else -> COMMS_RETRY_MS // server busy / other run active
            }
            PersonalBackupTrigger.await(wait)
        }
    }

    private var commsWakeLock: PowerManager.WakeLock? = null

    private fun acquireCommsWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            releaseCommsWakeLock()
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, COMMS_WAKE_LOCK_TAG)
            lock.setReferenceCounted(false)
            lock.acquire(COMMS_WAKE_LOCK_TIMEOUT_MS)
            commsWakeLock = lock
        } catch (e: Exception) {
            Log.w(TAG, "comms wake lock unavailable: " + e.javaClass.simpleName)
        }
    }

    private fun releaseCommsWakeLock() {
        runCatching { if (commsWakeLock?.isHeld == true) commsWakeLock?.release() }
        commsWakeLock = null
    }

    private fun checkStalled(context: Context, session: SessionStore) {
        val last = session.lastBackupHeartbeatAt
        if (last <= 0L) return
        val stalled = System.currentTimeMillis() - last > STALL_AFTER_MS
        if (stalled && session.backupPendingCount > 0 && session.galleryBackupEnabled) {
            BackupNotifications.notifyStalled(context)
        }
    }

    private fun notify(text: String) {
        runCatching {
            val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.notify(
                BackupNotifications.KEEPALIVE_NOTIFICATION_ID,
                BackupNotifications.buildKeepAlive(this, text),
            )
        }
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                BackupController.requestKick()
            }

            override fun onLost(network: Network) {
                BackupController.requestKick()
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                ) {
                    BackupController.requestKick()
                }
            }
        }
        try {
            cm.registerNetworkCallback(request, callback, mainHandler)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "registerNetworkCallback failed", e)
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(cb)
        }
    }

    /**
     * New / edited contact, new SMS or new call => wake the comms loop. Registering an observer
     * on a provider we cannot read throws SecurityException, so each is guarded
     * by the matching runtime permission.
     */
    private fun registerCommsObserver() {
        val targets = buildList {
            if (CommsAccess.hasContactsAccess(this@TrKeepAliveService)) {
                add(ContactsContract.Contacts.CONTENT_URI)
            }
            if (CommsAccess.hasSmsAccess(this@TrKeepAliveService)) {
                add(Telephony.Sms.CONTENT_URI)
            }
            if (CommsAccess.hasCallLogAccess(this@TrKeepAliveService)) {
                add(CallLog.Calls.CONTENT_URI)
            }
        }
        if (targets.isEmpty()) return
        synchronized(commsObservedUris) {
            val missing = targets.filterNot { it in commsObservedUris }
            if (missing.isEmpty()) return
            val observer = commsObserver ?: object : ContentObserver(mainHandler) {
                override fun onChange(selfChange: Boolean) {
                    // Comms loop only: a new SMS must not trigger a media rescan.
                    PersonalBackupTrigger.request()
                }
            }.also { commsObserver = it }
            try {
                missing.forEach { uri ->
                    contentResolver.registerContentObserver(uri, true, observer)
                    commsObservedUris.add(uri)
                }
            } catch (e: Exception) {
                Log.w(TAG, "registerCommsObserver failed: ${e.message}")
            }
        }
    }

    private fun unregisterCommsObserver() {
        val obs = commsObserver
        commsObserver = null
        synchronized(commsObservedUris) { commsObservedUris.clear() }
        if (obs == null) return
        runCatching { contentResolver.unregisterContentObserver(obs) }
    }

    /** New photo / screenshot / video => back up immediately, like Google Photos. */
    private fun registerMediaObserver() {
        if (mediaObserver != null) return
        val observer = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                BackupController.requestKick()
            }
        }
        try {
            contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer,
            )
            contentResolver.registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer,
            )
            mediaObserver = observer
        } catch (e: Exception) {
            Log.w(TAG, "registerContentObserver failed", e)
        }
    }

    private fun unregisterMediaObserver() {
        val obs = mediaObserver ?: return
        mediaObserver = null
        runCatching { contentResolver.unregisterContentObserver(obs) }
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            releaseWakeLock()
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            lock.setReferenceCounted(false)
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = lock
        } catch (e: Exception) {
            Log.w(TAG, "wake lock unavailable: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    /**
     * Swiped away from recents (0.16.3): many OEM builds kill the whole process
     * right after this callback, and START_STICKY alone is not always honoured.
     * Arm a one-shot restart alarm so the service comes back by itself.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (shouldStayAlive()) {
            KeepAliveRestarter.schedule(applicationContext, RESTART_AFTER_TASK_REMOVED_MS)
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun shouldStayAlive(): Boolean {
        if (stopRequested) return false
        val session = SessionStore(applicationContext)
        return session.isLoggedIn && session.anyBackupEnabled()
    }

    override fun onDestroy() {
        if (shouldStayAlive()) {
            // Killed by the system / OEM task cleaner, not by our own stop path.
            KeepAliveRestarter.schedule(applicationContext, RESTART_AFTER_DESTROY_MS)
        }
        loop?.cancel()
        scope.cancel()
        unregisterNetworkCallback()
        unregisterMediaObserver()
        unregisterCommsObserver()
        releaseWakeLock()
        releaseCommsWakeLock()
        running = false
        super.onDestroy()
    }

    @Volatile
    private var stopRequested = false

    companion object {
        private const val TAG = "TrKeepAlive"
        private const val RESTART_AFTER_TASK_REMOVED_MS = 1_500L
        private const val RESTART_AFTER_DESTROY_MS = 5_000L
        private const val ACTION_STOP = "trdriver.backup.stop"
        private const val WAKE_LOCK_TAG = "trdriver:gallery-backup"
        private const val WAKE_LOCK_TIMEOUT_MS = 10L * 60L * 1000L
        private const val WATCHDOG_MS = 15L * 60L * 1000L
        private const val CONTINUE_SOON_MS = 5L * 1000L
        private const val COMMS_DEBOUNCE_MS = 3L * 1000L
        private const val COMMS_RETRY_MS = 60L * 1000L
        private const val COMMS_WAKE_LOCK_TAG = "trdriver:comms-backup"
        private const val COMMS_WAKE_LOCK_TIMEOUT_MS = 3L * 60L * 1000L
        private const val STALL_AFTER_MS = 24L * 60L * 60L * 1000L
        private const val MAX_BATCHES_PER_CYCLE = 250
        private const val VERIFY_EVERY_CYCLES = 4

        @Volatile
        var running: Boolean = false
            private set

        fun startIfNeeded(context: Context) {
            val session = SessionStore(context)
            if (!session.isLoggedIn || !session.anyBackupEnabled()) {
                stop(context)
                return
            }
            val app = context.applicationContext
            try {
                val intent = Intent(app, TrKeepAliveService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    app.startForegroundService(intent)
                } else {
                    app.startService(intent)
                }
            } catch (e: Exception) {
                // Android 12+ refuses background FGS starts. WorkManager fallback
                // still runs, and the next user-visible launch re-arms the service.
                Log.w(TAG, "keep-alive start refused, using WorkManager fallback", e)
                BackupController.scheduleContinue(app, 15L)
                // Small comms rows go out on any network right away.
                BackupController.schedulePersonalNow(app)
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context.applicationContext, TrKeepAliveService::class.java)
                intent.action = ACTION_STOP
                context.applicationContext.stopService(intent)
            }
        }
    }
}
