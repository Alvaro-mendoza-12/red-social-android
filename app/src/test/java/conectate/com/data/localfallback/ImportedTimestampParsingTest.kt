package conectate.com.data.localfallback

import conectate.com.data.model.CommunityChannel
import conectate.com.data.model.CommunityMessage
import conectate.com.data.model.GroupMessage
import conectate.com.data.model.isEffectivelyPaused
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Imported rooms keep PostgreSQL text timestamps. Instant.parse only accepts offsets from JDK 12,
 * which Android 8-13 do not have, so these values must go through the shared message parser.
 */
class ImportedTimestampParsingTest {
    private val imported = "2025-03-01 12:00:00.123456+00"
    private val importedMillis = 1740830400123L

    @Test fun creatorAndEarlyMemberKeepImportedMessages() {
        assertTrue(CollectionHistoryAccess(isMember = true, allHistory = true).allows(imported))
        val member = CollectionHistoryAccess(isMember = true, joinedAt = "2025-02-01 00:00:00+00")
        assertTrue(member.allows(imported))
        assertTrue(member.allows("2025-03-01T07:00:00-05:00"))
        assertFalse(member.allows("2025-01-31 23:59:59+00"))
    }

    @Test fun importedGrantBoundsAndRetainedRangesStillApply() {
        val grant = CollectionHistoryAccess(isMember = true, joinedAt = "2025-06-01 00:00:00+00",
            historyFrom = "2025-03-01 00:00:00+00", historyUntil = "2025-03-31 23:59:59+00")
        assertTrue(grant.allows(imported))
        assertFalse(grant.allows("2025-04-15 00:00:00+00"))
        val departed = CollectionHistoryAccess(canReadHistory = true,
            retainedRanges = listOf(CollectionHistoryRange("2025-02-01 00:00:00+00", "2025-03-02 00:00:00+00")))
        assertTrue(departed.allows(imported))
        assertFalse(departed.allows("2025-03-03 00:00:00+00"))
    }

    @Test fun invalidTimestampsStillFailClosed() {
        val member = CollectionHistoryAccess(isMember = true, allHistory = true)
        assertFalse(member.allows(""))
        assertFalse(member.allows("ayer"))
    }

    @Test fun cachedGrantComparesImportedJoinDates() {
        val cached = CollectionHistoryAccess(isMember = true, joinedAt = "2025-02-01 00:00:00+00",
            historyFrom = "2025-01-01 00:00:00+00", historyUntil = "2025-01-15 00:00:00+00")
        assertEquals(cached, resolveCachedCollectionHistory(cached, "2025-02-01T00:00:00Z", false, true))
        val rejoined = resolveCachedCollectionHistory(cached, "2025-05-01 00:00:00+00", false, true)
        assertFalse(rejoined.allows("2025-01-10T00:00:00Z"))
    }

    @Test fun roomMessagesOrderByTheirRealTimeInsteadOfNow() {
        assertEquals(importedMillis, GroupMessage(created_at = imported).timestampMillis)
        assertEquals(importedMillis, CommunityMessage(created_at = imported).timestampMillis)
        // A negative offset used to get a "Z" appended, fail every parser and sort as "now".
        assertEquals(1740830400000L, GroupMessage(created_at = "2025-03-01T07:00:00-05:00").timestampMillis)
        assertEquals(1740830400000L, CommunityMessage(created_at = "2025-03-01T07:00:00-05:00").timestampMillis)
    }

    @Test fun pausedChannelEndsAtAnOffsetTimestamp() {
        val channel = CommunityChannel(id = "c", communityId = "k", name = "general", isPaused = true,
            pausedUntil = "2025-03-01T07:00:00-05:00")
        assertTrue(channel.isEffectivelyPaused(nowMillis = 1740830399000L))
        assertFalse(channel.isEffectivelyPaused(nowMillis = 1740830401000L))
        assertTrue(channel.copy(pausedUntil = null).isEffectivelyPaused(nowMillis = 1740830401000L))
    }
}
