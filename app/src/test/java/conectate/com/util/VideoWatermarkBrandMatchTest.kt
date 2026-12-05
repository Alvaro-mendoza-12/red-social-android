package conectate.com.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoWatermarkBrandMatchTest {
    private fun brand(raw: String) = VideoWatermarkDetector.findBrand(VideoWatermarkDetector.normalize(raw))

    @Test fun ordinaryFileNamesAndWordsDoNotBlockAnUpload() {
        assertNull(brand("3f2a7fb3-0c1d-4e9b-9fb0-aa12bb34cc56.mp4"))
        assertNull(brand("VID_20251205_143022.mp4"))
        assertNull(brand("mis shorts nuevos en la playa"))
        assertNull(brand("PXL_20251205_fbx.mp4"))
    }

    @Test fun platformWatermarksAndDownloadNamesAreStillDetected() {
        assertEquals("TikTok", brand("TikTok\n@creadora.oficial"))
        assertEquals("TikTok", brand("TikTokDownloader_1234.mp4"))
        assertEquals("CapCut", brand("Hecho con CapCut"))
        assertEquals("Facebook", brand("fb_video_2025.mp4"))
        assertEquals("Instagram Reels", brand("Reels de Instagram"))
        assertEquals("YouTube Shorts", brand("YouTube Shorts"))
    }
}
