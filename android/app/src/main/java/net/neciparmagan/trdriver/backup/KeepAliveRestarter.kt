package net.neciparmagan.trdriver.backup

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import net.neciparmagan.trdriver.data.SessionStore

/**
 * One-shot restart of the keep-alive service after the task was swiped away
 * or the service was killed (0.16.3).
 *
 * Uses an inexact while-idle alarm (no exact-alarm permission needed). From
 * the alarm broadcast Android 12+ only allows a foreground-service start when
 * the app is exempt from battery optimisation; otherwise the WorkManager
 * fallbacks (any-network comms worker, Wi-Fi media worker) take over and the
 * next user-visible launch / boot brings the service back.
 */
object KeepAliveRestarter {
    private const val TAG = "KeepAliveRestarter"
    const val ACTION_RESTART = "net.neciparmagan.trdriver.action.KEEPALIVE_RESTART"
    private const val REQUEST_CODE = 4211

    fun schedule(context: Context, delayMs: Long) {
        val app = context.applicationContext
        runCatching {
            val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = PendingIntent.getBroadcast(
                app,
                REQUEST_CODE,
                Intent(app, KeepAliveRestartReceiver::class.java).setAction(ACTION_RESTART),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            am.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + delayMs.coerceAtLeast(1_000L),
                pi,
            )
        }.onFailure { e -> Log.w(TAG, "restart alarm failed: " + e.javaClass.simpleName) }
    }

    /** Shared by the restart alarm and the watchdog worker. */
    fun restartNow(context: Context) {
        val app = context.applicationContext
        val session = SessionStore(app)
        if (!session.isLoggedIn || !session.anyBackupEnabled()) return
        try {
            BackupController.ensure(app, startForegroundService = !TrKeepAliveService.running)
        } catch (e: Exception) {
            Log.w(TAG, "restart failed: " + e.javaClass.simpleName)
            runCatching { BackupController.ensure(app) }
        }
        if (!TrKeepAliveService.running) {
            BackupController.schedulePersonalNow(app)
        }
    }
}

class KeepAliveRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != KeepAliveRestarter.ACTION_RESTART) return
        KeepAliveRestarter.restartNow(context)
    }
}
