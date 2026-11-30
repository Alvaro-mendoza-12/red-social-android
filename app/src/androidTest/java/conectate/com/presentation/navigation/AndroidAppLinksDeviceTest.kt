package conectate.com.presentation.navigation

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidAppLinksDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun handler(url: String): String? {
        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .setPackage(context.packageName)
        return context.packageManager.resolveActivity(browserIntent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.name
    }

    @Test
    fun androidOffersNovvinForSupportedPathsOnTheTwoVerifiedHosts() {
        for (host in listOf("novvinapp.com", "www.novvinapp.com")) {
            for (path in listOf("voice", "post", "app/feed/post", "app/profile", "u", "app/reels", "app/live", "group", "community")) {
                assertEquals("conectate.com.MainActivity", handler("https://$host/$path/ejemplo"))
            }
        }
    }

    @Test
    fun browserLinksDoNotClaimLegacyHostsAndCustomLinksStillResolve() {
        for (host in listOf("conectate.com", "www.conectate.com", "red-social-android.vercel.app")) {
            assertNull(handler("https://$host/post/ejemplo"))
        }
        assertNull(handler("http://novvinapp.com/post/ejemplo"))
        assertNull(handler("https://novvinapp.com/privacidad"))
        assertEquals("conectate.com.MainActivity", handler("conectate://post/ejemplo"))
    }
}
