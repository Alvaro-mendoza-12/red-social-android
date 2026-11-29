package conectate.com.presentation.social.components

import conectate.com.data.model.ActiveChallenge
import conectate.com.data.model.Challenge
import conectate.com.presentation.social.remainingSeconds
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class RoundRemainingSecondsTest {
    private fun round(
        expiresAt: String,
        status: String = "active",
        votingExpiresAt: String? = null,
    ) = ActiveChallenge("round", "challenge", Challenge("challenge", "Ronda", "", "text"),
        expiresAt, votingExpiresAt, status)

    @Test fun missingAndMalformedDatesDoNotCrashTheScreen() {
        assertEquals(0, remainingSeconds(null, 0))
        assertEquals(0, remainingSeconds(round("fecha antigua inválida"), 0))
    }
    @Test fun expiryAndTimezoneAreRespected() {
        assertEquals(60, remainingSeconds(round("1970-01-01T00:01:00Z"), 0))
        assertEquals(60, remainingSeconds(round("1969-12-31T19:01:00-05:00"), 0))
        assertEquals(1, remainingSeconds(round("1970-01-01T00:01:00Z"), 59_999))
        assertEquals(0, remainingSeconds(round("1970-01-01T00:01:00Z"), 60_000))
    }
    @Test fun extremeExpiryDoesNotOverflowTheCountdown() {
        assertEquals(Int.MAX_VALUE, remainingSeconds(round("9999-01-01T00:00:00Z"), 0))
        assertEquals(Int.MAX_VALUE, remainingSeconds(round(Instant.ofEpochMilli(Long.MAX_VALUE).toString()), 0))
        assertEquals(Int.MAX_VALUE, remainingSeconds(round("1970-01-01T00:00:00Z"), Long.MIN_VALUE))
    }

    @Test fun votingUsesItsOwnDeadlineWhenPresent() {
        val active = round("1970-01-01T00:01:00Z", votingExpiresAt = "1970-01-01T00:01:30Z")
        assertEquals(0, remainingSeconds(active, 60_000))
        assertEquals(30, remainingSeconds(active.copy(status = "voting"), 60_000))
        assertEquals(0, remainingSeconds(active.copy(status = "voting", votingExpiresAt = null), 60_000))
    }
}
