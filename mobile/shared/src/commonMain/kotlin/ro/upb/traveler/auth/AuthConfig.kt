package ro.upb.traveler.auth

import ro.upb.traveler.BuildConfig

/** Settings of the sign-in with the Traveler app provider in authentik. */
data class AuthConfig(
    /** Issuer of the provider. The discovery document is at `<issuer>/.well-known/openid-configuration`. */
    val issuer: String,
    /** Base URL of the tourist backend. */
    val apiBaseUrl: String,
    /** Where the provider sends the browser back to the app, for example `ro.upb.traveler:/oauth2redirect`. */
    val redirectUri: String,
    /** Public client of the provider: no client secret, PKCE protects the code. */
    val clientId: String = CLIENT_ID,
    val scopes: List<String> = SCOPES,
) {
    val discoveryUrl: String get() = issuer.trimEnd('/') + "/.well-known/openid-configuration"

    /** The scheme part of [redirectUri], used to catch the redirect in the browser session. */
    val redirectScheme: String get() = redirectUri.substringBefore(':')

    companion object {
        const val CLIENT_ID = "traveler-app"
        val SCOPES = listOf("openid", "profile", "email", "offline_access")

        /** The values compiled into the app, see the README for how to override them. */
        fun fromBuild() = AuthConfig(
            issuer = BuildConfig.OIDC_ISSUER,
            apiBaseUrl = BuildConfig.API_BASE_URL,
            redirectUri = BuildConfig.OIDC_REDIRECT_URI,
        )
    }
}
