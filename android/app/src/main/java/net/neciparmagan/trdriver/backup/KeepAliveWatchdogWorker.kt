package net.neciparmagan.trdriver.backup

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import net.neciparmagan.trdriver.data.SessionStore

/**
 * 15-minute keep-alive watchdog (0.16.3) without any network constraint.
 *
 * The media periodic worker only runs on Wi-Fi, so on mobile data nothing
 * used to notice a killed keep-alive service. This worker re-arms every
 * trigger and tries to bring the service back (allowed in the background on
 * Android 12+ when the app is exempt from battery optimisation); if the OS
 * refuses, it queues an immediate any-network comms run instead.
 */
class KeepAliveWatchdogWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext
        val session = SessionStore(app)
        if (!session.isLoggedIn || !session.anyBackupEnabled()) return Result.success()
        if (TrKeepAliveService.running) {
            BackupController.requestKick()
            return Result.success()
        }
        KeepAliveRestarter.restartNow(app)
        return Result.success()
    }
}
