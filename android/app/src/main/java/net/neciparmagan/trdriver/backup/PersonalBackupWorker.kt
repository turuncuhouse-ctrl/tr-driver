package net.neciparmagan.trdriver.backup

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import net.neciparmagan.trdriver.data.SessionStore

/**
 * Any-network fallback for the small personal backup (contacts, SMS, call log,
 * app usage) — 0.16.2.
 *
 * The media worker is constrained to UNMETERED (Wi-Fi) networks, so on mobile
 * data it never runs. This worker needs only CONNECTED, which lets the tiny
 * comms rows go out over mobile data when the keep-alive service is not alive.
 * It never starts a foreground service from the background.
 */
class PersonalBackupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext
        val session = SessionStore(app)
        if (!session.isLoggedIn || !session.anyCommsBackupEnabled()) {
            return Result.success()
        }
        // 0.16.3: a content-URI triggered run re-arms itself so the next new
        // SMS / call / contact edit fires again, even with the service dead.
        if (tags.contains(BackupController.TAG_PERSONAL_CONTENT)) {
            BackupController.armPersonalContentTrigger(app, rearm = true)
        }
        if (TrKeepAliveService.running) {
            // The service owns the work; just wake its comms loop.
            PersonalBackupTrigger.request()
            return Result.success()
        }
        return try {
            val result = PersonalBackupEngine.runBatch(app, isStopped = { isStopped })
            session.lastBackupHeartbeatAt = System.currentTimeMillis()
            if (result.morePending) {
                BackupController.schedulePersonalContinue(app, 30L)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "personal backup failed: " + e.javaClass.simpleName)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "PersonalBackupWorker"
    }
}
