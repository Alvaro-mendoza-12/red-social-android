package conectate.com.presentation.components

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessageLinkSummaryTest {
    @Test fun theFirstExternalLinkIsSummarisedFromItsAddressOnly() {
        val summary = messageLinkSummary("Mira esto: https://www.example.org/recetas/pan%20casero?x=1 y luego example.net")!!
        assertEquals("https://www.example.org/recetas/pan%20casero?x=1", summary.url)
        assertEquals("example.org", summary.site)
        assertEquals("/recetas/pan casero", summary.detail)
    }

    @Test fun aBareDomainOpensWithAGenericLabel() {
        assertEquals("Abrir enlace", messageLinkSummary("Entra a example.com")!!.detail)
    }

    @Test fun novvinContentLinksAreNotSummarisedBecauseTheyOpenInTheApp() {
        assertNull(messageLinkSummary("Mira https://conectate.com/post/12345678abcd"))
        assertEquals("example.org", messageLinkSummary("https://conectate.com/post/12345678abcd y https://example.org/x")!!.site)
    }

    @Test fun textWithoutWebLinksOrWithOnlyAnEmailHasNoCard() {
        assertNull(messageLinkSummary("Hola, ¿cómo estás?"))
        assertNull(messageLinkSummary("Escríbeme a hola@example.org"))
    }
}
