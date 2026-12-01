package ro.upb.traveler.auth

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The stored session cannot be used any more (no tokens, too old, or refused by the provider): sign in again. */
open class SessionExpiredException(message: String = "The session has expired") : Exception(message)

/** The backend answered 403 `ACCOUNT_DEACTIVATED` or `ACCOUNT_UNKNOWN`: the account is deactivated or deleted, so the session ends like after a 401. */
class AccountDeactivatedException : SessionExpiredException("The account is deactivated")

/**
 * Keeps the tokens up to date. One lock makes sure that parallel calls refresh once, which matters when the
 * provider rotates the refresh token (a second use of the old one would sign the user out).
 */
class TokenManager(
    private val store: TokenStore,
    private val oidc: OidcClient,
    private val clock: EpochClock = SystemEpochClock,
) {
    private val lock = Mutex()

    /** Saves the tokens of a code exchange. This is the login time. */
    suspend fun saveLogin(grant: TokenGrant) {
        val now = clock.nowMillis()
        store.write(
            StoredTokens(
                accessToken = grant.accessToken,
                accessTokenExpiresAt = now + grant.expiresInSeconds * 1000,
                refreshToken = grant.refreshToken,
                signedInAt = now,
            ),
        )
    }

    /** True if a refresh token is stored and is under 30 days old. Old tokens are deleted. */
    suspend fun hasRestorableSession(): Boolean = lock.withLock {
        val tokens = store.read() ?: return false
        if (isRefreshable(tokens)) return true
        store.clear()
        false
    }

    /** An access token that is valid for at least a short while, refreshed when needed. */
    suspend fun validAccessToken(): String = lock.withLock {
        val tokens = store.read() ?: throw SessionExpiredException("No tokens")
        if (tokens.accessTokenExpiresAt - clock.nowMillis() > EXPIRY_MARGIN_MS) tokens.accessToken else refreshLocked(tokens)
    }

    /**
     * The backend answered 401 for [rejected]. Refreshes once and returns the new access token; if another
     * call already did that, returns its result without a second refresh.
     */
    suspend fun refreshAfterRejection(rejected: String): String = lock.withLock {
        val tokens = store.read() ?: throw SessionExpiredException("No tokens")
        if (tokens.accessToken != rejected) tokens.accessToken else refreshLocked(tokens)
    }

    /** Deletes the stored tokens. */
    suspend fun clear() = lock.withLock { store.clear() }

    /** The stored tokens, for the logout. */
    suspend fun current(): StoredTokens? = lock.withLock { store.read() }

    private suspend fun refreshLocked(tokens: StoredTokens): String {
        val refreshToken = tokens.refreshToken
        if (refreshToken == null || !isRefreshable(tokens)) {
            store.clear()
            throw SessionExpiredException("The refresh token is missing or older than 30 days")
        }
        val grant = try {
            oidc.refresh(refreshToken)
        } catch (e: OidcException) {
            // Only a refusal ends the session. A network error or a server error keeps the tokens for later.
            if (e.kind == OidcException.Kind.InvalidGrant) {
                store.clear()
                throw SessionExpiredException("The provider refused the refresh token")
            }
            throw e
        }
        val now = clock.nowMillis()
        val updated = StoredTokens(
            accessToken = grant.accessToken,
            accessTokenExpiresAt = now + grant.expiresInSeconds * 1000,
            refreshToken = grant.refreshToken ?: refreshToken,
            // A new refresh token starts a new 30 days. An unchanged one keeps its age.
            signedInAt = if (grant.refreshToken != null) now else tokens.signedInAt,
        )
        store.write(updated)
        return updated.accessToken
    }

    private fun isRefreshable(tokens: StoredTokens) =
        tokens.refreshToken != null && clock.nowMillis() - tokens.signedInAt < REFRESH_TOKEN_LIFETIME_MS

    companion object {
        /** The refresh token lives 30 days, and so does the auto-login. */
        const val REFRESH_TOKEN_LIFETIME_MS = 30L * 24 * 60 * 60 * 1000

        /** An access token that ends in less than this is refreshed first. */
        const val EXPIRY_MARGIN_MS = 30_000L
    }
}
