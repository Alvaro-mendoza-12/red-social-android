package conectate.com.presentation.social

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromotionDestinationTest {
    @Test fun inAppSectionsAndPublicHttpsLinksAreAccepted() {
        for (destination in listOf("/app/messages", "/app/videos", "/app/social", "/app/games", "https://novvinapp.com/funciones"))
            assertTrue(destination, isPromotionDestinationValid(destination))
    }

    @Test fun incompleteOrUnsafeLinksAreRejectedBeforeAnyUpload() {
        for (destination in listOf("https://", "https:// ", "http://novvinapp.com", "https://localhost/x",
            "https://192.168.1.2/", "https://user:pw@novvinapp.com", "https://novvinapp.com:8443", "https://intranet", "javascript:alert(1)"))
            assertFalse(destination, isPromotionDestinationValid(destination))
    }
}
