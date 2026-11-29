package ro.upb.traveler.scan

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The camera preview that reads QR codes, filling its space. Android: CameraX with the bundled ML Kit barcode model.
 * iOS: AVFoundation with an `AVCaptureMetadataOutput` for QR codes. Both only read QR codes.
 *
 * [onCode] gets the text of a code on the main thread, in every frame that shows one (the screen debounces).
 * [onError] is called when the camera cannot be started (no camera, in use, disabled). The camera permission must be
 * granted before this is shown. [contentDescription] is read by the screen readers.
 */
@Composable
expect fun QrScannerView(
    onCode: (String) -> Unit,
    onError: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
)
