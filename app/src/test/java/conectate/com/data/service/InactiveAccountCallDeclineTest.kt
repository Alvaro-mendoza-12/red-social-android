package conectate.com.data.service

import android.app.Application
import conectate.com.data.auth.PreparedLocalAccount
import conectate.com.data.localfallback.LocalFallbackApiClient
import conectate.com.data.model.CallInvite
import conectate.com.data.model.StoredAccountSession
import conectate.com.data.repository.AccountSessionRepository
import conectate.com.data.repository.CallControlClient
import conectate.com.data.supabase.AuthService
import conectate.com.data.supabase.SupabaseConfig
import conectate.com.util.NotificationAccountTarget
import dagger.Lazy
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class)
class InactiveAccountCallDeclineTest {
    private val stored = StoredAccountSession(
        id = "saved", user_id = "recipient", email = "recipient@example.invalid",
        access_token = "saved-token", refresh_token = "saved-refresh",
    )
    private val target = NotificationAccountTarget(stored.user_id, stored.email)
    private val invite = CallInvite("call-id", "Llamada", "caller", "Persona", null, "dm", "chat-id", false)
    private val events = mutableListOf<String>()
    private var leaveStatus = HttpStatusCode.OK
    private val auth = mockk<AuthService>()
    private val accounts = mockk<AccountSessionRepository>()
    private val notifications = mockk<LocalFallbackApiClient>()
    private val client = HttpClient(MockEngine { request ->
        assertEquals("/v1/data/calls/call-id/leave", request.url.encodedPath)
        val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
        assertEquals("decline", body.getValue("action").jsonPrimitive.content)
        events += "leave ${request.headers[HttpHeaders.Authorization]}"
        respond("{}", leaveStatus, headersOf(HttpHeaders.ContentType, "application/json"))
    }) { install(ContentNegotiation) { json() } }
    private val config = mockk<SupabaseConfig>()
    private val router = IncomingCallAccountRouter(
        auth, Lazy { accounts }, Lazy { error("Unexpected switch") }, Lazy { error("Active call accessed") },
        notifications, CallControlClient(config, auth),
    )

    init {
        every { config.httpClient } returns client
        every { auth.getCurrentUserId() } returns "active"
        every { auth.getCurrentUserEmail() } returns "active@example.invalid"
        every { accounts.accounts } returns MutableStateFlow(listOf(stored))
        every { auth.isLocalFallbackStoredSessionToken(stored.access_token, stored.refresh_token) } returns true
        coEvery {
            notifications.createNotification(any(), "caller", "call_cancel", "call-id", null, any(), any())
        } coAnswers {
            events += "alert ${firstArg<String>()}"
            Result.success(null)
        }
    }

    @After fun close() = client.close()

    @Test fun recordsDeclineBeforeAlertingCallerWithTheStoredToken() = runBlocking {
        router.decline(invite, target).getOrThrow()
        assertEquals(listOf("leave Bearer saved-token", "alert saved-token"), events)
    }

    @Test fun failedLeaveDoesNotSendATerminalAlert() = runBlocking {
        leaveStatus = HttpStatusCode.Conflict
        assertTrue(router.decline(invite, target).isFailure)
        assertEquals(listOf("leave Bearer saved-token"), events)
    }

    @Test fun renewsOnlyTheRecipientSessionAndUsesItForBothOperations() = runBlocking {
        leaveStatus = HttpStatusCode.Unauthorized
        coEvery { accounts.prepareLocalAccount(stored.id) } coAnswers {
            events += "renew recipient"
            leaveStatus = HttpStatusCode.OK
            PreparedLocalAccount(stored.copy(access_token = "renewed-token"), mockk())
        }
        router.decline(invite, target).getOrThrow()
        assertEquals(listOf("leave Bearer saved-token", "renew recipient", "leave Bearer renewed-token", "alert renewed-token"), events)
    }
}
