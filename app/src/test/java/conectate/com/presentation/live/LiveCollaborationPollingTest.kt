package conectate.com.presentation.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveCollaborationPollingTest {
    private fun kotlinx.coroutines.test.TestScope.startRoomPolling(
        roomTimes: MutableList<Long>,
        invitationTimes: MutableList<Long> = mutableListOf(),
        pushed: () -> Boolean,
        changes: Channel<Unit>? = null,
    ) = backgroundScope.launch {
        pollLiveCollaboration(
            refreshInvitations = { invitationTimes += currentTime }, refreshCapabilities = {},
            refreshRoom = { roomTimes += currentTime }, refreshBattle = {}, refreshSupporters = {}, refreshGifts = {},
            invitationsPushed = pushed, roomPushed = pushed, roomChanges = changes,
        )
    }

    @Test fun `an active push subscription slows polling from 4 to 15 and 30 seconds`() = runTest {
        val room = mutableListOf<Long>()
        val invitations = mutableListOf<Long>()
        val job = startRoomPolling(room, invitations, pushed = { true })
        advanceTimeBy(60_001L)
        runCurrent()
        assertEquals(listOf(0L, 16_000L, 32_000L, 48_000L), room)
        assertEquals(listOf(0L, 32_000L), invitations)
        job.cancelAndJoin()
    }

    @Test fun `without a push subscription polling keeps its 4 second cadence`() = runTest {
        val room = mutableListOf<Long>()
        val job = startRoomPolling(room, pushed = { false })
        advanceTimeBy(12_001L)
        runCurrent()
        assertEquals(listOf(0L, 4_000L, 8_000L, 12_000L), room)
        job.cancelAndJoin()
    }

    @Test fun `a pushed change refreshes at once and a burst is coalesced`() = runTest {
        val room = mutableListOf<Long>()
        val changes = Channel<Unit>(Channel.CONFLATED)
        val job = startRoomPolling(room, pushed = { true }, changes = changes)
        runCurrent()
        advanceTimeBy(5_000L)
        repeat(20) { changes.trySend(Unit) }
        runCurrent()
        assertEquals(listOf(0L, 5_000L), room)
        repeat(20) { changes.trySend(Unit) }
        advanceTimeBy(999L)
        runCurrent()
        assertEquals(listOf(0L, 5_000L), room)
        advanceTimeBy(2L)
        runCurrent()
        assertEquals(listOf(0L, 5_000L, 6_000L), room)
        job.cancelAndJoin()
    }

    @Test fun `losing the subscription returns to fast polling within 4 seconds`() = runTest {
        val room = mutableListOf<Long>()
        var pushed = true
        val job = startRoomPolling(room, pushed = { pushed })
        advanceTimeBy(5_000L)
        pushed = false
        advanceTimeBy(3_001L)
        runCurrent()
        assertEquals(listOf(0L, 8_000L), room)
        job.cancelAndJoin()
    }

    @Test fun `slow capabilities never delay guest invitations`() = runTest {
        val capabilities = CompletableDeferred<Unit>()
        val invitationTimes = mutableListOf<Long>()
        var roomReads = 0
        val job = backgroundScope.launch {
            pollLiveCollaboration(
                refreshInvitations = { invitationTimes += currentTime },
                refreshCapabilities = { capabilities.await() },
                refreshRoom = { roomReads++ },
                refreshBattle = {}, refreshSupporters = {}, refreshGifts = {}
            )
        }
        runCurrent()
        assertEquals(listOf(0L), invitationTimes)
        advanceTimeBy(4_000L)
        runCurrent()
        assertEquals(listOf(0L, 4_000L), invitationTimes)
        assertEquals(0, roomReads)
        capabilities.complete(Unit)
        runCurrent()
        assertEquals(1, roomReads)
        job.cancelAndJoin()
        advanceTimeBy(8_000L)
        runCurrent()
        assertEquals(listOf(0L, 4_000L), invitationTimes)
    }

    @Test fun `independent optional reads run concurrently without overlapping cycles`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val started = mutableListOf<String>()
        suspend fun read(name: String) {
            started += name
            gate.await()
        }
        val job = backgroundScope.launch {
            pollLiveCollaboration(
                refreshInvitations = {}, refreshCapabilities = {},
                refreshRoom = { read("room") }, refreshBattle = { read("battle") },
                refreshSupporters = { read("supporters") }, refreshGifts = { read("gifts") }
            )
        }
        runCurrent()
        assertEquals(setOf("room", "battle", "supporters", "gifts"), started.toSet())
        assertEquals(4, started.size)
        advanceTimeBy(8_000L)
        runCurrent()
        assertEquals(4, started.size)
        job.cancelAndJoin()
    }

    @Test fun `cancellation stops polling even if an API converts it into failure`() = runTest {
        var reads = 0
        val job = backgroundScope.launch {
            pollLiveCollaboration(
                refreshInvitations = {
                    reads++
                    try { delay(60_000L) } catch (_: CancellationException) { }
                },
                refreshCapabilities = {}, refreshRoom = {}, refreshBattle = {},
                refreshSupporters = {}, refreshGifts = {}
            )
        }
        runCurrent()
        assertEquals(1, reads)
        job.cancelAndJoin()
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(1, reads)
    }
}
