package conectate.com.presentation.voicerooms

import android.view.View
import android.webkit.WebView
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.hamcrest.Matcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class VoiceRoomLinkDialogDeviceTest {
    @get:Rule val compose = createComposeRule()

    private fun webView(): WebView {
        lateinit var result: WebView
        onView(isAssignableFrom(WebView::class.java)).perform(object : ViewAction {
            override fun getConstraints(): Matcher<View> = isAssignableFrom(WebView::class.java)
            override fun getDescription() = "Ubicar la vista del enlace de la sala"
            override fun perform(controller: UiController, view: View) { result = view as WebView }
        })
        return result
    }

    @Test
    fun replacingTheLinkCreatesAPreviewForTheNewAddress() {
        val link = mutableStateOf("https://first-preview.invalid/")
        compose.setContent {
            MaterialTheme { VoiceRoomLinkDialog(link.value, onDismiss = {}) }
        }
        compose.onNodeWithText("first-preview.invalid").assertIsDisplayed()
        val first = webView()

        compose.runOnIdle { link.value = "https://second-preview.invalid/" }

        compose.onNodeWithText("second-preview.invalid").assertIsDisplayed()
        assertNotSame(first, webView())
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun closingTheRendererKeepsTheRoomOpenAndAllowsReopeningTheLink() {
        val link = "https://room-preview.invalid/"
        val dismissed = AtomicBoolean()
        compose.setContent {
            MaterialTheme { VoiceRoomLinkDialog(link, onDismiss = { dismissed.set(true) }) }
        }
        val first = webView()
        compose.runOnIdle {
            first.loadDataWithBaseURL(link, "<html><body>Vista de prueba</body></html>", "text/html", "UTF-8", null)
        }
        val retry = "room_link_retry"
        compose.waitUntil(15_000) {
            compose.runOnIdle { first.webViewRenderProcess != null && first.progress == 100 && first.contentHeight > 0 } &&
                compose.onAllNodesWithTag(retry).fetchSemanticsNodes().isEmpty()
        }
        compose.runOnIdle { assertTrue(first.webViewRenderProcess?.terminate() == true) }

        compose.waitUntil(15_000) { compose.onAllNodesWithTag(retry).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(retry).assertIsDisplayed().performClick()
        assertNotSame(first, webView())
        assertFalse(dismissed.get())
    }
}
