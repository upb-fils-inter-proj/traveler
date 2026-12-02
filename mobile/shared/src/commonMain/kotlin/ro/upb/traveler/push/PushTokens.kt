package ro.upb.traveler.push

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ro.upb.traveler.api.TouristApi

/** The device token calls of the tourist backend (a fake in the tests). */
interface DeviceTokenBackend {
    suspend fun register(platform: String, token: String)

    suspend fun unregister(token: String)
}

class TouristDeviceTokenBackend(private val api: TouristApi) : DeviceTokenBackend {
    override suspend fun register(platform: String, token: String) = api.registerDeviceToken(platform, token)

    override suspend fun unregister(token: String) = api.unregisterDeviceToken(token)
}

/**
 * Keeps the backend informed of the push token of this phone.
 *
 * - [start] (the app comes to the foreground) listens to the [registrar] and registers the token with
 *   `PUT /me/device-token` when there is one and the backend does not know it yet. A failed call is repeated at the next
 *   [start] or [sync], because the app calls them every time it comes to the foreground.
 * - [unregister] (sign-out) deletes the token with `DELETE /me/device-token`. Best effort: the backend also drops tokens
 *   that the provider rejects.
 *
 * The token is only registered while the notification [permission] is granted (the backend keeps device tokens only for
 * tourists who allow notifications): it is registered when the permission is granted, and deleted again when the user
 * takes the permission back. With [NoPushRegistrar] there is no token, so nothing is called.
 */
class PushTokens(
    private val backend: DeviceTokenBackend,
    private val registrar: PushRegistrar,
    private val scope: CoroutineScope,
    private val permission: PushPermission = GrantedPushPermission,
) {
    private var registered: String? = null
    private var watching: Job? = null

    fun start() {
        registrar.start { token -> scope.launch { register(token) } }
        watching?.cancel()
        watching = scope.launch {
            permission.state.collect { state ->
                if (state == NotificationPermission.Granted) sync() else dropToken()
            }
        }
    }

    fun stop() {
        watching?.cancel()
        watching = null
        registrar.stop()
    }

    /** Registers the current token if the backend does not have it. */
    suspend fun sync() {
        val token = registrar.currentToken() ?: return
        register(token)
    }

    suspend fun unregister() {
        val token = registered ?: registrar.currentToken() ?: return
        try {
            backend.unregister(token)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best effort.
        }
        registered = null
    }

    /** The permission is not granted (any more): the backend must not keep the token. */
    private suspend fun dropToken() {
        if (registered != null) unregister()
    }

    private suspend fun register(token: String) {
        if (permission.state.value != NotificationPermission.Granted) return
        if (token == registered) return
        try {
            backend.register(registrar.platform, token)
            registered = token
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The next start or sync tries again.
        }
    }
}
