package conectate.com.presentation.messages

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatVideoCompressionTest {
    private val mb = 1024L * 1024L

    @Test fun aPhoneRecordingAbove720pIsReEncoded() {
        // One minute of 1080p at 17 Mbps, as most phones record.
        assertTrue(chatVideoNeedsCompression(ChatVideoSource(1920, 1080, 60_000, 125 * mb)))
        assertTrue(chatVideoNeedsCompression(ChatVideoSource(2160, 3840, 20_000, 90 * mb)))
    }

    @Test fun a720pVideoWithAHighBitrateIsReEncoded() {
        // 720p at about 8 Mbps.
        assertTrue(chatVideoNeedsCompression(ChatVideoSource(720, 1280, 30_000, 30 * mb)))
    }

    @Test fun lightOrAlreadyCompactVideosAreSentAsTheyAre() {
        assertFalse("small files", chatVideoNeedsCompression(ChatVideoSource(1920, 1080, 10_000, 12 * mb)))
        // 720p at about 2.2 Mbps: already what the chat would produce.
        assertFalse(chatVideoNeedsCompression(ChatVideoSource(720, 1280, 120_000, 32 * mb)))
        assertFalse("unknown size", chatVideoNeedsCompression(ChatVideoSource(0, 0, 60_000, 100 * mb)))
    }
}
