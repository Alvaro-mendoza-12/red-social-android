package conectate.com.presentation.profile

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavController
import androidx.test.core.app.ApplicationProvider
import conectate.com.data.local.prefs.SettingsBackupManager
import conectate.com.data.local.prefs.ThemePreferences
import conectate.com.data.localfallback.LocalFallbackApiClient
import conectate.com.data.model.Chat
import conectate.com.data.repository.AuthRepository
import conectate.com.data.repository.MessageRepository
import conectate.com.data.repository.UserRepository
import conectate.com.data.repository.WebLoginPairingRepository
import conectate.com.data.supabase.AuthResponse
import conectate.com.data.supabase.AuthSessionMutationGuard
import conectate.com.presentation.navigation.Screen
import conectate.com.test.UnitTestApplication
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = UnitTestApplication::class)
class SettingsSupportContactTest {
    private class Fixture {
        private var account: String? = null
        private val visits = AuthSessionMutationGuard()
        private val store = ViewModelStore()
        private val context = ApplicationProvider.getApplicationContext<Application>()
        val api = mockk<LocalFallbackApiClient>()
        val messages = mockk<MessageRepository>()
        val nav = mockk<NavController>(relaxed = true)
        val model: SettingsViewModel

        init {
            val auth = mockk<AuthRepository>()
            every { auth.captureAccountLease() } answers { visits.captureAccountLease { account } }
            every { auth.getCurrentUserId() } answers { account }
            every { auth.getAuthStateFlow() } returns MutableStateFlow<AuthResponse?>(null)
            coEvery { auth.getCurrentAccessTokenAwait() } coAnswers { account?.let { "fixture-token" } }
            every { api.isConfigured } answers { account != null }
            val users = mockk<UserRepository>()
            coEvery { users.getAdditionalLoginEmails() } returns Result.success(emptyList())
            model = SettingsViewModel(users, auth, messages, mockk<ThemePreferences>(relaxed = true),
                mockk<WebLoginPairingRepository>(), api, mockk<SettingsBackupManager>())
            store.put("support", model)
        }

        fun startSession() { account = "fixture-account" }

        fun leaveAndReturnToSameAccount() {
            visits.invalidate { account = "other-account" }
            visits.invalidate { account = "fixture-account" }
        }
        fun contact(visit: Any, alias: String) = model.contactSupport(visit, alias, nav, context)
        fun requestDeletion(visit: Any, draft: String) = model.contactSupport(visit, "novvin", nav, context, draft)
        fun close() = store.clear()
    }

    @Test
    fun onlyTheLatestContactRequestCanNavigateAfterBothReplies() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture()
        val earlier = CompletableDeferred<Result<String>>()
        try {
            runCurrent()
            fixture.startSession()
            val visit = Any()
            coEvery { fixture.api.resolveSupportAdminId("fixture-token", "novvin") } coAnswers {
                withContext(NonCancellable) { earlier.await() }
            }
            coEvery { fixture.api.resolveSupportAdminId("fixture-token", "alvaro") } returns Result.success("current-support")
            coEvery { fixture.messages.getOrCreateChat(any(), any()) } returns Result.success(Chat())
            fixture.contact(visit, "novvin")
            runCurrent()
            fixture.contact(visit, "alvaro")
            runCurrent()
            earlier.complete(Result.success("previous-support"))
            runCurrent()
            coVerify(exactly = 0) { fixture.messages.getOrCreateChat(any(), "previous-support") }
            coVerify(exactly = 1) { fixture.messages.getOrCreateChat(any(), "current-support") }
            verify(exactly = 1) { fixture.nav.navigate(any<String>()) }
            verify(exactly = 1) { fixture.nav.navigate(Screen.Chat.createRoute(userId = "current-support")) }
        } finally {
            earlier.complete(Result.success("unused"))
            fixture.close()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun closingTheOwningSettingsVisitPreventsNavigationAfterTheChatReply() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture()
        val reply = CompletableDeferred<Result<Chat>>()
        try {
            runCurrent()
            fixture.startSession()
            val visit = Any()
            coEvery { fixture.api.resolveSupportAdminId("fixture-token", "novvin") } returns Result.success("support-test")
            coEvery { fixture.messages.getOrCreateChat(any(), "support-test") } coAnswers {
                withContext(NonCancellable) { reply.await() }
            }
            fixture.contact(visit, "novvin")
            runCurrent()
            coVerify(exactly = 1) { fixture.messages.getOrCreateChat(any(), "support-test") }
            fixture.model.cancelSupportContact(visit)
            reply.complete(Result.success(Chat()))
            runCurrent()
            verify(exactly = 0) { fixture.nav.navigate(any<String>()) }
        } finally {
            reply.complete(Result.success(Chat()))
            fixture.close()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun directoryReplyCannotFollowTheAccountIntoANewVisit() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture()
        val earlier = CompletableDeferred<Result<String>>()
        try {
            runCurrent()
            fixture.startSession()
            coEvery { fixture.api.resolveSupportAdminId("fixture-token", "novvin") } coAnswers { earlier.await() }
            coEvery { fixture.messages.getOrCreateChat(any()) } returns Result.success(Chat())
            coEvery { fixture.messages.getOrCreateChat(any(), any()) } returns Result.success(Chat())
            fixture.contact(Any(), "novvin")
            runCurrent()
            fixture.leaveAndReturnToSameAccount()
            earlier.complete(Result.success("previous-support"))
            runCurrent()
            coVerify(exactly = 0) { fixture.messages.getOrCreateChat(any()) }
            coVerify(exactly = 0) { fixture.messages.getOrCreateChat(any(), any()) }
            verify(exactly = 0) { fixture.nav.navigate(any<String>()) }
        } finally {
            earlier.complete(Result.success("unused"))
            fixture.close()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun accountDeletionCarriesTheExplicitDraftToTheOfficialChat() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val fixture = Fixture()
        try {
            runCurrent()
            fixture.startSession()
            val draft = "Solicito la eliminación de mi cuenta Novvin."
            coEvery { fixture.api.resolveSupportAdminId("fixture-token", "novvin") } returns Result.success("support-test")
            coEvery { fixture.messages.getOrCreateChat(any(), "support-test") } returns Result.success(Chat())
            fixture.requestDeletion(Any(), draft)
            runCurrent()
            verify(exactly = 1) {
                fixture.nav.navigate(Screen.Chat.createRoute(userId = "support-test", initialMessage = draft))
            }
        } finally {
            fixture.close()
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
