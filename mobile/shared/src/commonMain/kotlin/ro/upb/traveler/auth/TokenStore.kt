package ro.upb.traveler.auth

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import ro.upb.traveler.api.AppJson

/**
 * What the app keeps between launches.
 *
 * [signedInAt] is the time of the login, or of the last refresh that brought a new refresh token. The 30-day
 * auto-login counts from it, because the refresh token of the provider lives 30 days from its issue.
 */
@Serializable
data class StoredTokens(
    val accessToken: String,
    /** When the access token stops being valid, in milliseconds since 1970. */
    val accessTokenExpiresAt: Long,
    val refreshToken: String?,
    val signedInAt: Long,
)

/**
 * Safe place for the tokens: the Keychain on iOS, an AES-GCM key of the Android Keystore on Android.
 * Nothing else in the app may write tokens to disk or to logs.
 */
interface TokenStore {
    /** The stored tokens, or null if there are none or they cannot be read any more. */
    suspend fun read(): StoredTokens?

    suspend fun write(tokens: StoredTokens)

    suspend fun clear()
}

/** The bytes that the platform stores: the tokens as JSON. */
internal object TokenCodec {
    fun encode(tokens: StoredTokens): ByteArray = AppJson.encodeToString(tokens).encodeToByteArray()

    /** Null when the bytes are not a token record, for example after an app update that changed the format. */
    fun decode(bytes: ByteArray): StoredTokens? = runCatching { AppJson.decodeFromString<StoredTokens>(bytes.decodeToString()) }.getOrNull()
}
