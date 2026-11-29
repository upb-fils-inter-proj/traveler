package ro.upb.traveler.location

import ro.upb.traveler.map.GeoMath
import ro.upb.traveler.map.GeoPoint

/**
 * Decides between [AccuracyMode.High] and [AccuracyMode.Balanced]. High (GPS) costs the most battery, so it runs
 * only when a precise position is needed: the scanner is open, or the user is within
 * [LocationSettings.preciseRadiusM] of an attraction to check in at. It stays on until the user is beyond
 * [LocationSettings.preciseReleaseM] (a hysteresis, so that walking along the border does not switch every few seconds).
 * Without a position there is nothing to compare, so the cheap mode runs until the first fix.
 */
class AccuracyPolicy(private val settings: LocationSettings = LocationSettings()) {
    fun next(current: AccuracyMode, position: GeoPoint?, targets: List<GeoPoint>, scannerOpen: Boolean): AccuracyMode {
        if (scannerOpen) return AccuracyMode.High
        if (position == null || targets.isEmpty()) return AccuracyMode.Balanced
        val nearest = targets.minOf { GeoMath.distanceM(position, it) }
        val limit = if (current == AccuracyMode.High) settings.preciseReleaseM else settings.preciseRadiusM
        return if (nearest <= limit) AccuracyMode.High else AccuracyMode.Balanced
    }
}
