package conectate.com.presentation.profile

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import conectate.com.data.local.prefs.SettingsBackupManager
import conectate.com.data.local.prefs.ThemePreferences
import conectate.com.data.localfallback.LocalFallbackApiClient
import conectate.com.data.repository.AuthRepository
import conectate.com.data.repository.MessageRepository
import conectate.com.data.repository.UserRepository
import conectate.com.data.repository.WebLoginManagedSession
import conectate.com.data.repository.WebLoginPairingRepository
import conectate.com.data.supabase.AuthResponse
import conectate.com.data.supabase.AuthSessionMutationGuard
import conectate.com.test.UnitTestApplication
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = UnitTestApplication::class)
class SettingsWebSessionsOwnershipTest {
    private class Fixture {
        private val store = ViewModelStore()
        private val visits = AuthSessionMutationGuard()
        private var account: String? = null
        val auth = mockk<AuthRepository>()
        val repository = mockk<WebLoginPairingRepository>()
        val model: SettingsViewModel

        init {
            ApplicationProvider.getApplicationContext<Application>()
            every { auth.captureAccountLease() } answers { visits.captureAccountLease { account } }
            every { auth.getCurrentUserId() } answers { account }
            every { auth.getAuthStateFlow() } returns MutableStateFlow<AuthResponse?>(null)
            coEvery { auth.getCurrentAccessTokenAwait() } coAnswers { account?.let { "$it-token" } }
            val users = mockk<UserRepository>()
            coEvery { users.getAdditionalLoginEmails() } returns Result.success(emptyList())
            val api = mockk<LocalFallbackApiClient>()
            every { api.isConfigured } returns false
            model = SettingsViewModel(
                users, auth, mockk<MessageRepository>(), mockk<ThemePreferences>(relaxed = true),
                repository, api, mockk<SettingsBackupManager>(),
            )
            store.put("web-sessions", model)
        }

        // The visit changes immediately; the Flow observing the account ID may coalesce transitions.
        fun enter(id: String) { visits.invalidate { account = id } }
        fun close() = store.clear()
    }

    @Test
    fun lateListCannotOverwriteTheNewVisitOrReleaseItsProgress() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture()
        val oldResult = CompletableDeferred<Result<List<WebLoginManagedSession>>>()
        val newResult = CompletableDeferred<Result<List<WebLoginManagedSession>>>()
        try {
            runCurrent()
            fixture.enter("person")
            var loads = 0
            coEvery { fixture.repository.listActiveWebSessions("person-token") } coAnswers {
                loads++
                if (loads == 1) oldResult.await() else newResult.await()
            }
            fixture.model.loadWebSessions()
            runCurrent()
            fixture.enter("other")
            fixture.enter("person")
            fixture.model.loadWebSessions()
            runCurrent()
            oldResult.complete(Result.success(listOf(WebLoginManagedSession("old-browser"))))
            runCurrent()
            assertEquals(emptyList<WebLoginManagedSession>(), fixture.model.webSessions.value)
            assertTrue(fixture.model.webSessionsLoading.value)
            newResult.complete(Result.success(listOf(WebLoginManagedSession("current-browser"))))
            runCurrent()
            assertEquals(listOf("current-browser"), fixture.model.webSessions.value.map { it.sessionId })
            assertFalse(fixture.model.webSessionsLoading.value)
        } finally {
            oldResult.complete(Result.success(emptyList()))
            newResult.complete(Result.success(emptyList()))
            fixture.close()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun revokeDoesNotUseTheTokenReturnedAfterTheAccountSwitches() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture()
        val token = CompletableDeferred<String?>()
        try {
            runCurrent()
            fixture.enter("first")
            coEvery { fixture.auth.getCurrentAccessTokenAwait() } coAnswers { token.await() }
            coEvery { fixture.repository.revokeWebSession(any(), any()) } returns Result.success(Unit)
            fixture.model.revokeWebSession("first-browser")
            runCurrent()
            fixture.enter("second")
            token.complete("second-token")
            runCurrent()
            coVerify(exactly = 0) { fixture.repository.revokeWebSession(any(), any()) }
            assertFalse(fixture.model.webSessionsLoading.value)
        } finally {
            token.complete(null)
            fixture.close()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun closingSessionsInTheSameVisitPreservesTheNormalFlow() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture()
        try {
            runCurrent()
            fixture.enter("person")
            coEvery { fixture.repository.listActiveWebSessions("person-token") } returns Result.success(
                listOf(WebLoginManagedSession("browser-one"), WebLoginManagedSession("browser-two"))
            )
            coEvery { fixture.repository.revokeWebSession("browser-one", "person-token") } returns Result.success(Unit)
            coEvery { fixture.repository.revokeAllWebSessions("person-token") } returns Result.success(1)
            fixture.model.loadWebSessions()
            runCurrent()
            assertEquals(2, fixture.model.webSessions.value.size)
            fixture.model.revokeWebSession("browser-one")
            runCurrent()
            assertEquals(listOf("browser-two"), fixture.model.webSessions.value.map { it.sessionId })
            fixture.model.revokeAllWebSessions()
            runCurrent()
            assertTrue(fixture.model.webSessions.value.isEmpty())
            assertEquals("Se cerró 1 sesión web.", fixture.model.webSessionMessage.value)
            assertFalse(fixture.model.webSessionsLoading.value)
        } finally {
            fixture.close()
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
