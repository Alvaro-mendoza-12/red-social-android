package conectate.com.presentation.social

import android.app.Application
import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextMomentRendererTest {
    private val application: Application get() = RuntimeEnvironment.getApplication()

    @Test fun aWrittenMomentBecomesAPortraitJpegAndReplacesThePreviousRender() {
        val first = renderTextMomentImage(application, "Hola @ana, ¿café? ☕", TextMomentBackground.SUNSET, TextMomentFont.BOLD)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(first.path, bounds)
        assertEquals(1080, bounds.outWidth)
        assertEquals(1920, bounds.outHeight)
        assertEquals("image/jpeg", bounds.outMimeType)
        assertEquals(File(application.cacheDir, "text-moments"), first.parentFile)

        val longText = "palabra ".repeat(37).trim()
        val second = renderTextMomentImage(application, longText, TextMomentBackground.NIGHT, TextMomentFont.TYPEWRITER, previous = first)
        assertFalse("the previous render is removed", first.exists())
        assertTrue(second.length() > 0)
        second.delete()
    }

    @Test fun emptyOrTooLongTextIsNotPublishable() {
        assertFalse(isPublishableTextMoment("   "))
        assertTrue(isPublishableTextMoment("😀".repeat(MAX_TEXT_MOMENT_LENGTH)))
        assertFalse(isPublishableTextMoment("a".repeat(MAX_TEXT_MOMENT_LENGTH + 1)))
        assertTrue(runCatching {
            renderTextMomentImage(application, " ", TextMomentBackground.NOVVIN, TextMomentFont.CLASSIC)
        }.isFailure)
    }

    @Test fun shortTextIsLargeAndLongTextShrinks() {
        val sizes = listOf(10, 50, 100, 180, 300).map(::textMomentFontSizeSp)
        assertEquals(sizes.sortedDescending(), sizes)
        assertTrue(sizes.first() > sizes.last())
    }

    @Test fun mentionsAreFoundOnceEachAndCappedAtEight() {
        assertEquals(listOf("ana", "luis"), momentMentionHandles("Con @ana y @luis, otra vez @Ana. correo@ejemplo.com"))
        assertEquals(8, momentMentionHandles((1..12).joinToString(" ") { "@user$it" }).size)
        assertEquals(emptyList<String>(), momentMentionHandles(null))
        assertEquals(listOf(4..7), textMomentMentionRanges("Hey @ana"))
    }
}
