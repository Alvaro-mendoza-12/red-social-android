package conectate.com.data.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserSuspensionTimestampTest {
    private fun suspendedUntil(value: String?) = User(is_suspended = true, suspension_end_date = value)

    @Test fun expiredSuspensionWithAnOffsetEndsInsteadOfLastingForever() {
        assertFalse(suspendedUntil("2020-01-01T07:00:00-05:00").isSuspendedNow)
        assertFalse(suspendedUntil("2020-01-01 12:00:00.123456+00").isSuspendedNow)
        assertFalse(suspendedUntil("2020-01-01 12:00:00").isSuspendedNow)
    }

    @Test fun activeOrUnreadableSuspensionsStayActive() {
        assertTrue(suspendedUntil("2999-01-01T07:00:00-05:00").isSuspendedNow)
        assertTrue(suspendedUntil("2999-01-01 12:00:00+00").isSuspendedNow)
        assertTrue(suspendedUntil(null).isSuspendedNow)
        assertTrue(suspendedUntil("pronto").isSuspendedNow)
        assertFalse(User(is_suspended = false, suspension_end_date = "2999-01-01T00:00:00Z").isSuspendedNow)
    }
}
