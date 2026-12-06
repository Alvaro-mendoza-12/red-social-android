package conectate.com.presentation.live

import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Guest acceptance stays responsive even when optional room data is slow.
 *
 * Polling is the fallback for the realtime pushes. While [invitationsPushed] or [roomPushed]
 * reports an active subscription, the matching loop polls only every [pushedIntervalMillis]
 * (invitations: twice that) and [roomChanges] wakes the room loop at once when the server
 * announces a change. A burst of pushes is coalesced: a woken refresh runs at once and the loop
 * then waits [minRefreshSpacingMillis] before it can read again. If the subscription drops, the next check,
 * at most [intervalMillis] later, returns to fast polling.
 *
 * Before: every viewer read five endpoints every 4 s (about 1.25 requests per second each).
 */
internal suspend fun pollLiveCollaboration(
    refreshInvitations: suspend () -> Unit,
    refreshCapabilities: suspend () -> Unit,
    refreshRoom: suspend () -> Unit,
    refreshBattle: suspend () -> Unit,
    refreshSupporters: suspend () -> Unit,
    refreshGifts: suspend () -> Unit,
    intervalMillis: Long = 4_000L,
    pushedIntervalMillis: Long = 15_000L,
    invitationsPushed: () -> Boolean = { false },
    roomPushed: () -> Boolean = { false },
    roomChanges: ReceiveChannel<Unit>? = null,
    minRefreshSpacingMillis: Long = 1_000L,
) = coroutineScope {
    require(intervalMillis > 0L && pushedIntervalMillis >= intervalMillis && minRefreshSpacingMillis >= 0L)
    launch {
        while (isActive) {
            refreshInvitations()
            // Some API methods return cancellation as Result.failure. Never
            // start another polling cycle after our parent has been cancelled.
            ensureActive()
            awaitNextRefresh(intervalMillis, pushedIntervalMillis * 2, invitationsPushed, wake = null)
        }
    }
    launch {
        refreshCapabilities()
        ensureActive()
        var wokenByPush = false
        while (isActive) {
            coroutineScope {
                launch { refreshRoom() }
                launch { refreshBattle() }
                launch { refreshSupporters() }
                launch { refreshGifts() }
            }
            ensureActive()
            // A pushed change is read at once; pushes during this pause collapse into one read.
            if (wokenByPush) delay(minRefreshSpacingMillis)
            wokenByPush = awaitNextRefresh(intervalMillis, pushedIntervalMillis, roomPushed, roomChanges)
        }
    }
}

/**
 * Waits for the next cycle and returns true when a push woke it. Checks the subscription every
 * [fastMillis], so losing it never leaves the loop on the slow interval.
 */
private suspend fun awaitNextRefresh(
    fastMillis: Long,
    slowMillis: Long,
    pushed: () -> Boolean,
    wake: ReceiveChannel<Unit>?,
): Boolean {
    var waited = 0L
    while (true) {
        val woke = if (wake == null) {
            delay(fastMillis)
            false
        } else {
            val received = withTimeoutOrNull(fastMillis) { wake.receiveCatching() }
            when {
                received == null -> false
                received.isSuccess -> true
                // A closed channel stops waking; keep the polling cadence.
                else -> { delay(fastMillis); false }
            }
        }
        if (woke) return true
        waited += fastMillis
        if (!pushed() || waited >= slowMillis) return false
    }
}
