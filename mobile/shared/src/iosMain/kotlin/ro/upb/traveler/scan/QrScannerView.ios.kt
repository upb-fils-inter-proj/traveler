package ro.upb.traveler.scan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFoundation.AVCaptureConnection
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVCaptureDeviceInput
import platform.AVFoundation.AVCaptureMetadataOutput
import platform.AVFoundation.AVCaptureMetadataOutputObjectsDelegateProtocol
import platform.AVFoundation.AVCaptureOutput
import platform.AVFoundation.AVCaptureSession
import platform.AVFoundation.AVCaptureVideoOrientationLandscapeLeft
import platform.AVFoundation.AVCaptureVideoOrientationLandscapeRight
import platform.AVFoundation.AVCaptureVideoOrientationPortrait
import platform.AVFoundation.AVCaptureVideoOrientationPortraitUpsideDown
import platform.AVFoundation.AVCaptureVideoPreviewLayer
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVMetadataMachineReadableCodeObject
import platform.AVFoundation.AVMetadataObjectTypeQRCode
import platform.CoreGraphics.CGRectMake
import platform.QuartzCore.CATransaction
import platform.UIKit.UIDevice
import platform.UIKit.UIDeviceOrientation
import platform.UIKit.UIView
import platform.UIKit.accessibilityLabel
import platform.UIKit.isAccessibilityElement
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue

/**
 * AVFoundation: an `AVCaptureSession` with the back camera and an `AVCaptureMetadataOutput` that reports QR codes
 * only, shown through a UIView with an `AVCaptureVideoPreviewLayer`. The session starts and stops off the main thread,
 * because `startRunning` blocks.
 */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun QrScannerView(
    onCode: (String) -> Unit,
    onError: () -> Unit,
    contentDescription: String,
    modifier: Modifier,
) {
    val currentOnCode by rememberUpdatedState(onCode)
    val currentOnError by rememberUpdatedState(onError)
    val capture = remember { QrCapture(onCode = { currentOnCode(it) }, onError = { currentOnError() }) }
    capture.view.accessibilityLabel = contentDescription
    DisposableEffect(capture) {
        capture.start()
        onDispose { capture.stop() }
    }
    UIKitView(
        factory = { capture.view },
        modifier = modifier.semantics { this.contentDescription = contentDescription },
        properties = UIKitInteropProperties(isInteractive = false, isNativeAccessibilityEnabled = true),
    )
}

/** The view of the preview: the layer of the camera always has the size of the view, and turns with the phone. */
@OptIn(ExperimentalForeignApi::class)
private class PreviewView(private val previewLayer: AVCaptureVideoPreviewLayer) : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    init {
        isAccessibilityElement = true
        layer.addSublayer(previewLayer)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        // Without this, the layer would animate to the new size.
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        previewLayer.frame = bounds
        previewLayer.connection?.let { connection ->
            if (connection.isVideoOrientationSupported()) {
                videoOrientationOf(UIDevice.currentDevice.orientation)?.let { connection.videoOrientation = it }
            }
        }
        CATransaction.commit()
    }
}

@OptIn(ExperimentalForeignApi::class)
private class QrCapture(private val onCode: (String) -> Unit, private val onError: () -> Unit) {
    private val session = AVCaptureSession()
    private val previewLayer = AVCaptureVideoPreviewLayer(session = session).apply { videoGravity = AVLayerVideoGravityResizeAspectFill }

    // The output keeps its delegate weakly: this object keeps it.
    private val delegate = MetadataDelegate(onCode)
    private var running = false
    val view: UIView = PreviewView(previewLayer)

    fun start() {
        val device = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo)
        val input = device?.let { AVCaptureDeviceInput.deviceInputWithDevice(it, error = null) }
        val output = AVCaptureMetadataOutput()
        if (input == null || !session.canAddInput(input) || !session.canAddOutput(output)) {
            // No camera (a simulator), or the camera is in use or disabled.
            onError()
            return
        }
        session.addInput(input)
        session.addOutput(output)
        // The types can only be set after the output is in the session.
        output.setMetadataObjectsDelegate(delegate, dispatch_get_main_queue())
        output.metadataObjectTypes = listOf(AVMetadataObjectTypeQRCode)
        running = true
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) { session.startRunning() }
    }

    fun stop() {
        if (!running) return
        running = false
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) { session.stopRunning() }
    }
}

/** The preview turns with the phone. The two landscape modes are mirrored between UIDevice and AVFoundation. */
private fun videoOrientationOf(orientation: UIDeviceOrientation): Long? = when (orientation) {
    UIDeviceOrientation.UIDeviceOrientationPortrait -> AVCaptureVideoOrientationPortrait
    UIDeviceOrientation.UIDeviceOrientationPortraitUpsideDown -> AVCaptureVideoOrientationPortraitUpsideDown
    UIDeviceOrientation.UIDeviceOrientationLandscapeLeft -> AVCaptureVideoOrientationLandscapeRight
    UIDeviceOrientation.UIDeviceOrientationLandscapeRight -> AVCaptureVideoOrientationLandscapeLeft
    else -> null
}

private class MetadataDelegate(private val onCode: (String) -> Unit) : NSObject(), AVCaptureMetadataOutputObjectsDelegateProtocol {
    override fun captureOutput(output: AVCaptureOutput, didOutputMetadataObjects: List<*>, fromConnection: AVCaptureConnection) {
        didOutputMetadataObjects
            .firstNotNullOfOrNull { (it as? AVMetadataMachineReadableCodeObject)?.stringValue }
            ?.let(onCode)
    }
}
