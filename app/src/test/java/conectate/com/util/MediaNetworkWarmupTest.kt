package conectate.com.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaNetworkWarmupTest {
    @Test fun `warms the edge root and the public readiness check only`() {
        assertEquals(
            listOf("https://media.example.dev/", "https://api.example.net/ready"),
            MediaNetworkWarmup.warmupUrls("https://media.example.dev/some/path?x=1#f", "https://api.example.net"),
        )
    }

    @Test fun `never warms a storage path, credentials or cleartext origins`() {
        val urls = MediaNetworkWarmup.warmupUrls(
            "http://media.example.dev",
            "https://user:secret@api.example.net/storage/v1/object/public/videos/a.mp4",
        )
        assertTrue(urls.isEmpty())
        val backendOnly = MediaNetworkWarmup.warmupUrls("", "https://api.example.net/storage/v1/object/x")
        assertEquals(listOf("https://api.example.net/ready"), backendOnly)
    }

    @Test fun `the same origin is warmed once`() {
        assertEquals(
            listOf("https://api.example.net/", "https://api.example.net/ready"),
            MediaNetworkWarmup.warmupUrls("https://api.example.net", "https://api.example.net"),
        )
    }

    @Test fun `warms again only after idle connections may have closed`() {
        assertTrue(MediaNetworkWarmup.shouldWarm(10_000L, Long.MIN_VALUE))
        assertFalse(MediaNetworkWarmup.shouldWarm(10_000L + MediaNetworkWarmup.MIN_INTERVAL_MS - 1, 10_000L))
        assertTrue(MediaNetworkWarmup.shouldWarm(10_000L + MediaNetworkWarmup.MIN_INTERVAL_MS, 10_000L))
    }
}
