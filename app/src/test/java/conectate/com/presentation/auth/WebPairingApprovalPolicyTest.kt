package conectate.com.presentation.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPairingApprovalPolicyTest {
    @Test fun localServerApprovesWithItsValidAccessSessionWithoutAnUnneededRefreshToken() {
        assertTrue(webPairingApprovalSessionValid("valid-access", "", false))
    }
    @Test fun legacySupabaseApprovalStillRequiresBothTokens() {
        assertFalse(webPairingApprovalSessionValid("valid-access", "", true))
        assertTrue(webPairingApprovalSessionValid("valid-access", "valid-refresh", true))
    }
    @Test fun guestOrEmptySessionsCannotApproveTheBrowser() {
        assertFalse(webPairingApprovalSessionValid("", "valid-refresh", false))
        assertFalse(webPairingApprovalSessionValid(" ", "valid-refresh", true))
    }
    @Test fun aScannedPendingPairingWaitsForTheUserInsteadOfApprovingItself() {
        assertFalse(webPairingContinuesAfterScan(linkAfterScan = true, status = "pending"))
        assertTrue(webPairingShowsApprovalChoice("pending"))
        assertTrue(webPairingShowsStatusCard(linkAfterScan = true, status = "pending"))
    }
    @Test fun onlyAnAlreadyApprovedScanContinuesToTheBrowserLink() {
        assertTrue(webPairingContinuesAfterScan(linkAfterScan = true, status = "approved"))
        assertFalse(webPairingContinuesAfterScan(linkAfterScan = false, status = "approved"))
        assertFalse(webPairingShowsStatusCard(linkAfterScan = true, status = "approved"))
        assertFalse(webPairingShowsStatusCard(linkAfterScan = true, status = "consumed"))
    }
    @Test fun finishedPairingsOfferNoApprovalButtons() {
        for (status in listOf("approved", "consumed", "rejected", "expired", null)) assertFalse(webPairingShowsApprovalChoice(status))
        assertTrue(webPairingShowsStatusCard(linkAfterScan = true, status = "expired"))
        assertTrue(webPairingShowsStatusCard(linkAfterScan = false, status = "approved"))
    }
}
