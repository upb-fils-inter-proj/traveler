package ro.upb.traveler.push

/**
 * The push provider of the phone: Firebase Cloud Messaging on Android, APNs on iOS. The app only knows this interface,
 * so the rest of the push code (registering the token, showing the alert) is the same on both platforms and tested.
 *
 * Both platforms use [NoPushRegistrar] for now: the owner has not added a Firebase project or an Apple push key yet, and
 * the backend sends pushes to a log. The danger alerts still reach the user through the 15 second poll during a route
 * and the 60 second catalogue sync. See "Push notifications" in the README for how to switch a provider on.
 */
interface PushRegistrar {
    /** The value of `platform` of `PUT /me/device-token`: `android` or `ios`. */
    val platform: String

    /** Starts listening: [onToken] is called with the token of the phone, now if there is one, and again when it changes. */
    fun start(onToken: (String) -> Unit)

    fun stop()

    /** The token of the phone now, or null when there is none (no provider, no permission, no network yet). */
    suspend fun currentToken(): String?
}

/** A registrar without a provider: there is never a token, so the backend is never called. */
class NoPushRegistrar(override val platform: String) : PushRegistrar {
    override fun start(onToken: (String) -> Unit) = Unit

    override fun stop() = Unit

    override suspend fun currentToken(): String? = null
}

/** The registrar of this platform ([NoPushRegistrar] until a provider is switched on). */
expect fun createPushRegistrar(): PushRegistrar
