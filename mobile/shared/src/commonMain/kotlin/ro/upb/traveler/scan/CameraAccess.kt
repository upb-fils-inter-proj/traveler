package ro.upb.traveler.scan

import androidx.compose.runtime.Composable

/** The state of the camera permission of the app. */
enum class CameraPermission {
    /** The user was not asked yet: the scan screen shows the system dialog at once. */
    NotAsked,

    Granted,

    /** The user said no (or the system does not show the dialog any more): only the settings of the app can change it. */
    Denied,
}

/** Maps what a platform knows to a [CameraPermission]. [asked] is true when the system dialog was shown (and refused). */
fun cameraPermissionOf(granted: Boolean, asked: Boolean): CameraPermission = when {
    granted -> CameraPermission.Granted
    asked -> CameraPermission.Denied
    else -> CameraPermission.NotAsked
}

/** The scan screen asks by itself the first time it opens; after a refusal it explains and points to the settings. */
fun shouldAskNow(permission: CameraPermission, alreadyAsked: Boolean): Boolean = permission == CameraPermission.NotAsked && !alreadyAsked

/** The camera permission for the scan screen. Android shows the runtime dialog, iOS the AVFoundation one. */
interface CameraAccess {
    val permission: CameraPermission

    /** Shows the system dialog. The new state arrives in [permission]. */
    fun request()

    /** Opens the settings page of the app, where the user can turn the camera on (Android: app details, iOS: app settings). */
    fun openSettings()
}

/** Remembers the [CameraAccess] of the platform; [permission][CameraAccess.permission] is read again when the app resumes. */
@Composable
expect fun rememberCameraAccess(): CameraAccess
