package conectate.com.data.repository

import conectate.com.data.model.TypingParticipant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TypingParticipantsTest {
    private val ttl = 9_000L

    @Test fun typingExpiresFromArrivalOnThisDevice() {
        val shown = typingParticipantsAfterEvent(emptyList(), "ana", " Ana ", isTyping = true, receivedAtMs = 100_000L, ttlMs = ttl)
        assertEquals(listOf(TypingParticipant("ana", "Ana", 100_000L)), shown)
        assertEquals(shown, pruneTypingParticipants(shown, 109_000L, ttl))
        assertTrue(pruneTypingParticipants(shown, 109_001L, ttl).isEmpty())
    }

    @Test fun stopReplacesAndBlankNamesStayReadable() {
        val typing = typingParticipantsAfterEvent(emptyList(), "ana", "", isTyping = true, receivedAtMs = 1_000L, ttlMs = ttl)
        assertEquals("Alguien", typing.single().displayName)
        val refreshed = typingParticipantsAfterEvent(typing, "ANA", "Ana", isTyping = true, receivedAtMs = 5_000L, ttlMs = ttl)
        assertEquals(listOf(TypingParticipant("ANA", "Ana", 5_000L)), refreshed)
        assertTrue(typingParticipantsAfterEvent(refreshed, "ana", "Ana", isTyping = false, receivedAtMs = 6_000L, ttlMs = ttl).isEmpty())
    }

    @Test fun participantsAreOrderedByName() {
        val first = typingParticipantsAfterEvent(emptyList(), "b", "Beto", true, 1_000L, ttl)
        val both = typingParticipantsAfterEvent(first, "a", "ana", true, 2_000L, ttl)
        assertEquals(listOf("ana", "Beto"), both.map { it.displayName })
    }
}
