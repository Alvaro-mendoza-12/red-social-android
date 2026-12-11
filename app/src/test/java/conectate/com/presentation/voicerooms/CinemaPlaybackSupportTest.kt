package conectate.com.presentation.voicerooms

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Every link the cinema policy accepts must map to a media source that this
 * build can create. Media3 throws IllegalStateException from setMediaItem when
 * a stream type has no bundled module (DASH and SmoothStreaming are not).
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CinemaPlaybackSupportTest {
    private val candidates = listOf(
        "https://cdn.example.com/media/movie.mp4",
        "https://cdn.example.com/media/movie.m4v",
        "https://cdn.example.com/media/movie.webm",
        "https://cdn.example.com/media/master.m3u8",
        "https://cdn.example.com/media/manifest.mpd",
        "https://cdn.example.com/media/movie.ism/Manifest",
        "https://archive.org/download/item/manifest.mpd",
        "https://archive.org/download/item/movie.isml/manifest",
        "https://archive.org/download/item/movie",
    )

    @Test
    fun `accepted cinema links can be prepared by the bundled media modules`() {
        val factory = DefaultMediaSourceFactory(RuntimeEnvironment.getApplication())
        val unplayable = candidates
            .filter { CinemaSourcePolicy.validateManualUrl(it).isValid }
            .filter { url -> runCatching { factory.createMediaSource(MediaItem.fromUri(url)) }.isFailure }
        assertTrue("Accepted but unplayable: $unplayable", unplayable.isEmpty())
    }

    @Test
    fun `progressive and HLS links stay accepted`() {
        listOf(
            "https://cdn.example.com/media/movie.mp4",
            "https://cdn.example.com/media/master.m3u8",
            "https://archive.org/download/item/movie",
        ).forEach { assertTrue(it, CinemaSourcePolicy.validateManualUrl(it).isValid) }
    }
}
