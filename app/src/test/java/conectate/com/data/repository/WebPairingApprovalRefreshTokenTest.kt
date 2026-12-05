package conectate.com.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebPairingApprovalRefreshTokenTest {
    @Test fun ubuntuApprovalNeverSendsThePhoneRefreshToken() {
        assertNull(webPairingApprovalRefreshToken("phone-refresh", required = false))
        assertNull(webPairingApprovalRefreshToken("", required = false))
    }

    @Test fun legacyApprovalStillSendsItsRequiredToken() {
        assertEquals("phone-refresh", webPairingApprovalRefreshToken(" phone-refresh ", required = true))
        assertNull(webPairingApprovalRefreshToken(" ", required = true))
    }
}
