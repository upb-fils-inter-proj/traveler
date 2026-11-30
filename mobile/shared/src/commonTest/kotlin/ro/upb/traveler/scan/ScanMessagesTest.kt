package ro.upb.traveler.scan

import kotlin.test.Test
import kotlin.test.assertEquals

/** Each failure of a scan has its own text, so the user is told what went wrong. */
class ScanMessagesTest {
    private val failures = listOf(
        ScanFailure.InvalidCode,
        ScanFailure.Closed("A"),
        ScanFailure.Dangerous("A", null),
        ScanFailure.WeakGps,
        ScanFailure.TooFar("A", 80),
        ScanFailure.ProfileIncomplete,
        ScanFailure.NotConfigured,
        ScanFailure.Network,
        ScanFailure.FeatureUnavailable,
        ScanFailure.Unexpected,
    )

    @Test
    fun everyFailureHasADifferentText() {
        val keys = failures.map { it.messageRes().key }
        assertEquals(failures.size, keys.toSet().size)
    }

    @Test
    fun theTextsAreTheOnesOfTheBackendCodes() {
        assertEquals("scan_error_invalid", ScanFailure.InvalidCode.messageRes().key)
        assertEquals("scan_error_too_far", ScanFailure.TooFar(null, null).messageRes().key)
        assertEquals("scan_error_network", ScanFailure.Network.messageRes().key)
    }
}
