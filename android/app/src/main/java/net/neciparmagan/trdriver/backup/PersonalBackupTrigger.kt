package net.neciparmagan.trdriver.backup

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Wake channel for the contacts/SMS/call-log loop (0.16.2), separate from the
 * media loop so a new SMS or call is pushed within seconds even while a long
 * Wi-Fi media upload is running. Conflated: bursts collapse into one run.
 */
object PersonalBackupTrigger {
    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun request() {
        runCatching { wake.trySend(Unit) }
    }

    suspend fun await(timeoutMs: Long) {
        runCatching {
            withTimeoutOrNull(timeoutMs.coerceAtLeast(1_000L)) { wake.receive() }
        }
    }
}
