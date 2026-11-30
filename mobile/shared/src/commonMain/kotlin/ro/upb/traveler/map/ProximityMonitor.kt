package ro.upb.traveler.map

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The attraction the user can check in at, and how far it is. */
data class NearbyAttraction(val attraction: MapAttraction, val distanceM: Double)

/** The user is "near" an attraction at 50 m or less (AC-12). */
const val NEARBY_RADIUS_M = 50.0

/**
 * Finds the attraction that is within [radiusM] of the user, from the cached catalogue and the position of the
 * phone. It uses no network: it works offline and answers in microseconds. [nearby] is null when the user is not
 * near any attraction that can be checked in, so the highlight and the shortcut disappear when the user walks away.
 *
 * Only open, unclaimed and not dangerous attractions count (see [MapAttraction.canCheckIn]). If two are in range,
 * the nearest one wins.
 */
class ProximityMonitor(private val radiusM: Double = NEARBY_RADIUS_M) {
    private val state = MutableStateFlow<NearbyAttraction?>(null)

    val nearby: StateFlow<NearbyAttraction?> = state.asStateFlow()

    /** Call with every new position and every new catalogue. A null [position] (no fix yet) clears the state. */
    fun update(position: GeoPoint?, attractions: List<MapAttraction>): NearbyAttraction? {
        val result = position?.let { nearest(it, attractions, radiusM) }
        state.value = result
        return result
    }

    companion object {
        /** The nearest attraction in [attractions] that [canCheckIn][MapAttraction.canCheckIn] within [radiusM] of [position]. */
        fun nearest(position: GeoPoint, attractions: List<MapAttraction>, radiusM: Double = NEARBY_RADIUS_M): NearbyAttraction? =
            attractions
                .filter { it.canCheckIn }
                .map { NearbyAttraction(it, GeoMath.distanceM(position, it.position)) }
                .filter { it.distanceM <= radiusM }
                .minByOrNull { it.distanceM }
    }
}
