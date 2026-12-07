package conectate.com.data.supabase

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSessionRefreshPolicyTest {
    private val now = 1_000_000_000L
    private val never = 0L

    private fun allowed(
        force: Boolean = false,
        expiring: Boolean = false,
        success: Long = never,
        attempt: Long = never,
        running: Boolean = false,
    ) = LocalSessionRefreshPolicy.mayUseStoredToken(force, expiring, now, success, attempt, running)

    @Test fun `a valid token does not wait for the startup refresh that is running`() {
        assertTrue(allowed(running = true))
    }

    @Test fun `a never validated session waits when no refresh is running`() {
        assertFalse(allowed())
    }

    @Test fun `a token about to expire always waits for the refresh`() {
        assertFalse(allowed(expiring = true, running = true))
        assertFalse(allowed(expiring = true, success = now - 1_000L))
    }

    @Test fun `a forced refresh never takes the shortcut`() {
        assertFalse(allowed(force = true, running = true, success = now - 1_000L))
    }

    @Test fun `recent validation or attempt keeps the existing intervals`() {
        assertTrue(allowed(success = now - LocalSessionRefreshPolicy.VALIDATION_INTERVAL_MS + 1))
        assertFalse(allowed(success = now - LocalSessionRefreshPolicy.VALIDATION_INTERVAL_MS))
        assertTrue(allowed(attempt = now - LocalSessionRefreshPolicy.ATTEMPT_INTERVAL_MS + 1))
        assertFalse(allowed(attempt = now - LocalSessionRefreshPolicy.ATTEMPT_INTERVAL_MS))
    }
}
