package ro.upb.traveler.api

import kotlinx.serialization.Serializable

/** One entry of `GET /features`. [reason] is null, `unavailable` or `maintenance`. Keys that this app does not know are ignored. */
@Serializable
data class FeatureFlagDto(val key: String, val enabled: Boolean, val reason: String? = null)

/** Answer of `GET /features`. */
@Serializable
data class FeaturesDto(val flags: List<FeatureFlagDto> = emptyList(), val updatedAt: String? = null)

/** The extra properties of a gated answer: `503` with `code` `FEATURE_UNAVAILABLE` and the `feature` that is off. */
@Serializable
internal data class FeatureProblemDto(val code: String? = null, val feature: String? = null)

/** The `code` of a 403 problem answer; the tourist backend sets it on the account check. */
@Serializable
internal data class AccountProblemDto(val code: String? = null)
