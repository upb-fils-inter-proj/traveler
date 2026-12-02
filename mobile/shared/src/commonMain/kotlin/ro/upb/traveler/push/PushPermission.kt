package ro.upb.traveler.push

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The state of the permission to show notifications. */
enum class NotificationPermission {
    /** Allowed, or not needed on this system (Android before 13). */
    Granted,

    /** The system dialog has not been shown yet. */
    NotAsked,

    /** The user refused (or took the permission back in the settings). */
    Denied,
}

/**
 * The permission to show notifications (Android 13 and later: `POST_NOTIFICATIONS`). The backend only stores the device
 * token of a tourist who allows notifications, so [PushTokens] registers the token while the state is
 * [NotificationPermission.Granted] and deletes it when the permission is taken back.
 */
interface PushPermission {
    val state: StateFlow<NotificationPermission>

    /** Shows the system dialog. It does nothing when the permission is granted, or when the system will not ask again. */
    fun request()
}

/** For a platform that needs no permission, or has no push provider yet (iOS for now): never asks. */
object GrantedPushPermission : PushPermission {
    override val state: StateFlow<NotificationPermission> = MutableStateFlow(NotificationPermission.Granted)

    override fun request() = Unit
}

/**
 * The short explanation before the system dialog. It is shown when the tourist starts a route (only a tourist on a
 * route gets danger notifications), not at the first launch, and only while the system has not been asked. "Not now"
 * keeps it away until the app is started again; everything else works without the permission.
 */
class PushPermissionPrompt(private val permission: PushPermission) {
    private val mutableVisible = MutableStateFlow(false)
    private var declined = false

    val visible: StateFlow<Boolean> = mutableVisible.asStateFlow()

    /** The tourist starts a route. */
    fun onRouteStarted() {
        if (permission.state.value == NotificationPermission.NotAsked && !declined) mutableVisible.update { true }
    }

    /** "Allow": the system dialog follows. */
    fun allow() {
        mutableVisible.update { false }
        permission.request()
    }

    /** "Not now". */
    fun notNow() {
        declined = true
        mutableVisible.update { false }
    }
}
