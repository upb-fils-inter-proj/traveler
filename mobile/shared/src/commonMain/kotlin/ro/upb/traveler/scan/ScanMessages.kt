package ro.upb.traveler.scan

import org.jetbrains.compose.resources.StringResource
import ro.upb.traveler.resources.Res
import ro.upb.traveler.resources.scan_error_closed
import ro.upb.traveler.resources.scan_error_dangerous
import ro.upb.traveler.resources.scan_error_feature_unavailable
import ro.upb.traveler.resources.scan_error_invalid
import ro.upb.traveler.resources.scan_error_network
import ro.upb.traveler.resources.scan_error_not_configured
import ro.upb.traveler.resources.scan_error_profile
import ro.upb.traveler.resources.scan_error_too_far
import ro.upb.traveler.resources.scan_error_unexpected
import ro.upb.traveler.resources.scan_error_weak_gps

/** The text of a failure. [TooFar][ScanFailure.TooFar] with a known distance has its own text, see the scan screen. */
fun ScanFailure.messageRes(): StringResource = when (this) {
    ScanFailure.InvalidCode -> Res.string.scan_error_invalid
    is ScanFailure.Closed -> Res.string.scan_error_closed
    is ScanFailure.Dangerous -> Res.string.scan_error_dangerous
    ScanFailure.WeakGps -> Res.string.scan_error_weak_gps
    is ScanFailure.TooFar -> Res.string.scan_error_too_far
    ScanFailure.ProfileIncomplete -> Res.string.scan_error_profile
    ScanFailure.NotConfigured -> Res.string.scan_error_not_configured
    ScanFailure.FeatureUnavailable -> Res.string.scan_error_feature_unavailable
    ScanFailure.Network -> Res.string.scan_error_network
    ScanFailure.Unexpected -> Res.string.scan_error_unexpected
}
