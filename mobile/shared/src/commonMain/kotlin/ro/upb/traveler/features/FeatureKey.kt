package ro.upb.traveler.features

/** The features that the backend can switch off, with the key that `GET /features` and the 503 answers use. */
enum class FeatureKey(val wire: String) {
    Checkin("checkin"),
    Routes("routes"),
    Marketplace("marketplace"),
    Vouchers("vouchers"),
    Profile("profile"),
    Alerts("alerts"),
    ;

    companion object {
        fun fromWire(key: String?): FeatureKey? = entries.firstOrNull { it.wire == key }

        /**
         * The feature that a call to [path] belongs to, or null when the path is not gated. A good answer on such a
         * path shows that the feature works again. The paths are those of the tourist backend (no prefix: the base URL is
         * added by the client). `POST /vouchers` (redeem) belongs to the marketplace, `GET /me/vouchers` to the vouchers.
         * Each path is matched whole or followed by `/`, so that a path with the same start (for example `/vouchers-x`) is not mapped.
         * The longer path comes first (`/routes/current/alerts` before `/routes`).
         */
        fun forPath(path: String): FeatureKey? {
            val clean = path.substringBefore('?')
            return when {
                isUnder(clean, "/claims") -> Checkin
                isUnder(clean, "/routes/current/alerts") -> Alerts
                isUnder(clean, "/routes") -> Routes
                isUnder(clean, "/rewards") || isUnder(clean, "/vouchers") -> Marketplace
                isUnder(clean, "/me/vouchers") -> Vouchers
                isUnder(clean, "/me/profile") || isUnder(clean, "/me/phone") -> Profile
                else -> null
            }
        }

        private fun isUnder(path: String, prefix: String) = path == prefix || path.startsWith("$prefix/")
    }
}

/** Why a feature is off, for the text that the user reads. */
enum class FeatureReason {
    /** A module or an external service fails (also what a failing call of this phone means). */
    Unavailable,

    /** The administrators switched it off for maintenance. */
    Maintenance,
    ;

    companion object {
        fun fromWire(reason: String?): FeatureReason = if (reason == "maintenance") Maintenance else Unavailable
    }
}

/** What a screen needs to know about a feature: use it, or show the "temporarily unavailable" state. */
sealed interface FeatureAccess {
    data object Enabled : FeatureAccess

    data class Disabled(val reason: FeatureReason) : FeatureAccess

    val isEnabled: Boolean get() = this is Enabled
}

/** Tells [FeatureFlags] what the calls of the app found out. [ro.upb.traveler.api.ApiClient] reports to it. */
interface FeatureReporter {
    /** A gated call answered 503 `FEATURE_UNAVAILABLE`. [feature] is the `feature` of the answer. */
    fun featureUnavailable(feature: String?, retryAfterSeconds: Long?)

    /** A call to [path] got no answer or a 5xx answer. */
    fun callFailed(path: String)

    /** A call to [path] got an answer from a working service. */
    fun callSucceeded(path: String)
}
