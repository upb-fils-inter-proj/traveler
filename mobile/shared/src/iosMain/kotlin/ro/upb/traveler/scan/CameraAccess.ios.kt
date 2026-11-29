package ro.upb.traveler.scan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVAuthorizationStatusNotDetermined
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.requestAccessForMediaType
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

private fun currentPermission(): CameraPermission {
    val status = AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)
    return cameraPermissionOf(granted = status == AVAuthorizationStatusAuthorized, asked = status != AVAuthorizationStatusNotDetermined)
}

/** AVFoundation: the camera authorization status, the system dialog and the settings page of the app. */
@Composable
actual fun rememberCameraAccess(): CameraAccess {
    var permission by remember { mutableStateOf(currentPermission()) }
    // The user may have changed the permission in the settings of the app.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { permission = currentPermission() }

    return remember(permission) {
        object : CameraAccess {
            override val permission: CameraPermission = permission

            override fun request() {
                AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { _ ->
                    // The answer comes on a background queue.
                    dispatch_async(dispatch_get_main_queue()) { permission = currentPermission() }
                }
            }

            override fun openSettings() {
                val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
                UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any?>(), completionHandler = null)
            }
        }
    }
}
