package ro.upb.traveler.location

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The banner on top of the map. */
enum class LocationBanner {
    None,

    /** Orange: the position is not accurate. It is dimmed and check-in is off. */
    GpsWeak,

    /** Red: no GPS signal. The last known position stays, dimmed, and check-in is off. */
    GpsLost,

    /** Red: the position could not be sent to the server. Nothing else is blocked. */
    ServerError,

    /** Green, 2 seconds: the problem is over. */
    Recovered,
}

/**
 * Turns the GPS issue and the upload failures into one banner. Lost GPS wins over a server error, which wins over a
 * weak GPS. When the last problem goes away every old banner is replaced by the green [LocationBanner.Recovered]
 * for [LocationSettings.recoveredBannerMs], then nothing is shown. If a problem comes back meanwhile it replaces the
 * green banner at once.
 */
class LocationFeedback(
    private val scope: CoroutineScope,
    gpsIssue: StateFlow<GpsIssue>,
    serverFailing: StateFlow<Boolean>,
    private val settings: LocationSettings = LocationSettings(),
) {
    private val mutableBanner = MutableStateFlow(LocationBanner.None)
    val banner: StateFlow<LocationBanner> = mutableBanner.asStateFlow()

    private val mutableDimmed = MutableStateFlow(false)

    /** True while the GPS is lost or weak: the dot of the user is drawn dimmed. */
    val dimmed: StateFlow<Boolean> = mutableDimmed.asStateFlow()

    private var problemShown = false
    private var recoveredTimer: Job? = null

    init {
        scope.launch {
            combine(gpsIssue, serverFailing) { gps, server -> gps to server }.collect { (gps, server) ->
                mutableDimmed.value = gps != GpsIssue.None
                val problem = when {
                    gps == GpsIssue.Lost -> LocationBanner.GpsLost
                    server -> LocationBanner.ServerError
                    gps == GpsIssue.Weak -> LocationBanner.GpsWeak
                    else -> null
                }
                if (problem != null) {
                    recoveredTimer?.cancel()
                    problemShown = true
                    mutableBanner.value = problem
                } else if (problemShown) {
                    problemShown = false
                    mutableBanner.value = LocationBanner.Recovered
                    recoveredTimer?.cancel()
                    recoveredTimer = scope.launch {
                        delay(settings.recoveredBannerMs)
                        mutableBanner.value = LocationBanner.None
                    }
                }
            }
        }
    }

    /** Forgets everything shown (the app went to the background): no "recovered" banner for a problem nobody saw end. */
    fun reset() {
        recoveredTimer?.cancel()
        problemShown = false
        mutableBanner.value = LocationBanner.None
    }
}
