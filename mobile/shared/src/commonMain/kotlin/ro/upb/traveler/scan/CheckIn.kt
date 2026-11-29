package ro.upb.traveler.scan

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ro.upb.traveler.api.ClaimRefusal
import ro.upb.traveler.api.ClaimRequestDto
import ro.upb.traveler.api.ClaimResponse
import ro.upb.traveler.api.FeatureUnavailableException
import ro.upb.traveler.api.NetworkException
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.auth.OidcException
import ro.upb.traveler.auth.SessionExpiredException
import ro.upb.traveler.data.AttractionCache
import ro.upb.traveler.location.UserLocation

/** What a check-in came to. [attractionId] is the attraction of the scanned code, when it could be read from it. */
sealed interface CheckInOutcome {
    /** [routeCompleted] is true when this claim was the last stop of the active route; [bonusPoints] is then its bonus. */
    data class Claimed(
        val attractionId: String,
        val pointsAwarded: Int,
        val pointsBalance: Int,
        val routeCompleted: Boolean = false,
        val bonusPoints: Int = 0,
    ) : CheckInOutcome

    /** The user had claimed it before: nothing is awarded, and the app learns about the claim. */
    data class AlreadyClaimed(val attractionId: String?) : CheckInOutcome

    data class Refused(val reason: ClaimRefusal, val attractionId: String?) : CheckInOutcome

    /** No answer from the backend (no connection, timeout). The same scan can be sent again. */
    data object NoConnection : CheckInOutcome

    /** The backend switched check-in off (503 `FEATURE_UNAVAILABLE`). The user is not signed out. */
    data object FeatureUnavailable : CheckInOutcome

    /** The session ended: the app opens the login screen by itself. */
    data object SessionEnded : CheckInOutcome
}

/**
 * Sends a scanned code with the position to `POST /claims` and, when the backend has recorded the claim, makes the
 * rest of the app see it at once: the attraction is marked claimed in the local cache (the map shows its marker green
 * without a reload), the balance is published in [points], and a catalogue sync is started in [syncScope]. The
 * version of the catalogue includes the number of claims of the user, so that sync is a 200 with the confirmed data.
 * [onClaimed] is told about each claim (and about an "already yours" answer) with the route completion of the answer, so
 * that the active route can follow.
 */
class CheckIn(
    private val api: TouristApi,
    private val cache: AttractionCache,
    private val points: PointsBalance,
    private val syncScope: CoroutineScope,
    private val sync: suspend () -> Unit,
    private val onClaimed: (attractionId: String, routeCompleted: Boolean, bonusPoints: Int) -> Unit = { _, _, _ -> },
) {
    suspend fun claim(code: String, fix: UserLocation): CheckInOutcome {
        val scanned = QrCode.attractionId(code)
        val response = try {
            api.claim(ClaimRequestDto(code, fix.latitude, fix.longitude, (fix.accuracyM ?: 0f).toDouble()))
        } catch (e: CancellationException) {
            throw e
        } catch (_: FeatureUnavailableException) {
            return CheckInOutcome.FeatureUnavailable
        } catch (_: NetworkException) {
            return CheckInOutcome.NoConnection
        } catch (_: SessionExpiredException) {
            return CheckInOutcome.SessionEnded
        } catch (_: OidcException) {
            // The token refresh failed for a reason other than a refusal (no connection, provider error): try again later.
            return CheckInOutcome.NoConnection
        }
        return when (response) {
            is ClaimResponse.Claimed -> {
                val claim = response.claim
                // The answer is in: finish the bookkeeping even if the user left the screen meanwhile.
                withContext(NonCancellable) {
                    cache.markClaimed(claim.attractionId)
                    points.update(claim.pointsBalance)
                    onClaimed(claim.attractionId, claim.routeCompleted, claim.bonusPoints)
                }
                refreshCatalogue()
                CheckInOutcome.Claimed(claim.attractionId, claim.pointsAwarded, claim.pointsBalance, claim.routeCompleted, claim.bonusPoints)
            }
            is ClaimResponse.Refused -> when (response.reason) {
                ClaimRefusal.AlreadyClaimed -> {
                    // The backend knows the claim, the cache may not (another phone, or a lost answer): learn it.
                    scanned?.let { id ->
                        withContext(NonCancellable) {
                            cache.markClaimed(id)
                            onClaimed(id, false, 0)
                        }
                    }
                    refreshCatalogue()
                    CheckInOutcome.AlreadyClaimed(scanned)
                }
                else -> CheckInOutcome.Refused(response.reason, scanned)
            }
        }
    }

    private fun refreshCatalogue() {
        syncScope.launch { sync() }
    }
}
