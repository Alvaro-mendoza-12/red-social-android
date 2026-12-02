package conectate.com.data.localfallback

import conectate.com.data.supabase.AuthSessionMutationGuard
import conectate.com.test.UnitTestApplication
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.Date
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = UnitTestApplication::class)
class UbuntuRealtimeReconnectTest {
    private class Fixture(time: TestScope) {
        val guard = AuthSessionMutationGuard()
        var token = "first-token"
        val attempts = mutableListOf<Long>()
        val sockets = mutableListOf<RecordingRealtimeSocket>()
        val listeners = mutableListOf<WebSocketListener>()
        val client = UbuntuRealtimeClient(
            { guard.captureAccountLease { "a" } }, { token }, guard::commitForLease,
            { _, listener ->
                attempts += time.testScheduler.currentTime
                listeners += listener
                RecordingRealtimeSocket().also { sockets += it }
            },
            time.backgroundScope, { time.testScheduler.currentTime }, Random(17),
        )

        init {
            client.replaceUserSubscription("a")
            client.updateAccessToken(token)
        }
    }

    @Test fun subscribingDuringAnOutageDoesNotOpenAnotherSocketImmediately() = runTest {
        val f = Fixture(this)
        f.listeners.single().onClosed(f.sockets.single(), 1013, "Try again later")
        repeat(128) { f.client.subscribe("chat:room:group:$it") }
        assertEquals(1, f.sockets.size)
        advanceTimeBy(1_801)
        f.listeners.last().onMessage(f.sockets.last(), """{"type":"connected"}""")
        assertEquals(2, f.sockets.size)
        assertEquals(3, f.sockets.last().sent.size)
    }

    @Test fun acknowledgesThePeerCloseSoTheServerCanFinishTheHandshake() = runTest {
        val f = Fixture(this)
        val socket = f.sockets.single()
        f.listeners.single().onClosing(socket, 1012, "Service restart")
        assertEquals(listOf(1012 to null), socket.closes)
    }

    @Test fun aRevokedCredentialWaitsForAReplacementBeforeReconnecting() = runTest {
        val f = Fixture(this)
        f.listeners.single().onClosed(f.sockets.single(), 4401, "WEB_SESSION_REVOKED")
        f.client.updateAccessToken(f.token)
        f.client.replaceUserSubscription("a")
        advanceTimeBy(60_000)
        assertEquals(1, f.sockets.size)
        f.token = "renewed-token"
        f.client.updateAccessToken(f.token)
        assertEquals(2, f.sockets.size)
    }

    @Test fun aCloseFrameWithoutStatusIsAcknowledgedWithALegalCode() = runTest {
        val f = Fixture(this)
        f.listeners.single().onClosing(f.sockets.single(), 1005, "")
        assertEquals(listOf(1000 to null), f.sockets.single().closes)
    }

    @Test fun shortConnectionsBackOffToACapAndAStableConnectionRestoresFastRecovery() = runTest {
        val f = Fixture(this)
        val windows = listOf(1_800L, 3_600L, 7_200L, 8_000L, 8_000L, 8_000L)
        for (window in windows) {
            f.listeners.last().onMessage(f.sockets.last(), """{"type":"connected"}""")
            val started = testScheduler.currentTime
            val count = f.attempts.size
            f.listeners.last().onClosed(f.sockets.last(), 1013, "Try again later")
            advanceTimeBy(window)
            runCurrent()
            assertEquals(count + 1, f.attempts.size)
            assertTrue(f.attempts.last() - started in window / 2..window)
        }
        f.listeners.last().onMessage(f.sockets.last(), """{"type":"connected"}""")
        advanceTimeBy(30_000)
        // A duplicate greeting must not restart the connection's age.
        f.listeners.last().onMessage(f.sockets.last(), """{"type":"connected"}""")
        val started = testScheduler.currentTime
        f.listeners.last().onClosed(f.sockets.last(), 1012, "Service restart")
        advanceTimeBy(1_801)
        assertTrue(f.attempts.last() - started in 900L..1_800L)
    }

    @Test fun replacingTheTokenCancelsThePreviousTimerAndIgnoresLateCallbacks() = runTest {
        val f = Fixture(this)
        val first = f.sockets.single()
        val oldListener = f.listeners.single()
        oldListener.onClosed(first, 1013, "Try again later")
        f.token = "new-token"
        f.client.updateAccessToken(f.token)
        oldListener.onClosed(first, 4401, "SESSION_EXPIRED")
        advanceTimeBy(60_000)
        assertEquals(2, f.sockets.size)
        f.listeners.last().onMessage(f.sockets.last(), """{"type":"connected"}""")
        assertEquals(1, f.sockets.last().sent.size)
    }

    @Test fun endingTheAccountVisitWhileWaitingPreventsTheNextDial() = runTest {
        val f = Fixture(this)
        f.listeners.single().onClosed(f.sockets.single(), 1013, "Try again later")
        f.guard.invalidate {}
        advanceTimeBy(60_000)
        assertEquals(1, f.sockets.size)
    }

    @Test fun authenticationTimeoutRetriesTheCurrentCredential() = runTest {
        val f = Fixture(this)
        f.listeners.single().onClosed(f.sockets.single(), 4401, "AUTHENTICATION_TIMEOUT")
        advanceTimeBy(1_801)
        assertEquals(2, f.sockets.size)
    }

    @Test fun addsJitterAfterTheServerCooldownForQuotaAndOverloadResponses() = runTest {
        for (status in listOf(429, 503)) {
            val f = Fixture(this)
            val socket = f.sockets.single()
            val response = Response.Builder().request(socket.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("Busy").header("Retry-After", "12").build()
            f.listeners.single().onFailure(socket, IOException("Busy"), response)
            advanceTimeBy(12_900)
            assertEquals(1, f.sockets.size)
            advanceTimeBy(901)
            assertEquals(2, f.sockets.size)
        }
    }

    @Test fun honorsAnHttpDateAndFallsBackToBackoffOnAnInvalidDate() = runTest {
        val f = Fixture(this)
        val socket = f.sockets.single()
        val response = Response.Builder().request(socket.request()).protocol(Protocol.HTTP_1_1)
            .code(503).message("Busy")
        val headers = okhttp3.Headers.Builder().add("Retry-After", Date(System.currentTimeMillis() + 20_000)).build()
        f.listeners.single().onFailure(socket, IOException("Busy"), response.headers(headers).build())
        advanceTimeBy(19_000)
        assertEquals(1, f.sockets.size)
        advanceTimeBy(3_000)
        assertEquals(2, f.sockets.size)
        f.listeners.last().onFailure(f.sockets.last(), IOException("Busy"), response.header("Retry-After", "later").build())
        advanceTimeBy(3_601)
        assertEquals(3, f.sockets.size)
    }
}
