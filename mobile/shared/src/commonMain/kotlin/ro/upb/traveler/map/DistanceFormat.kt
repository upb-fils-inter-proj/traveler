package ro.upb.traveler.map

import kotlin.math.roundToInt

/**
 * Distances for the cards: whole metres under 100 m, tens of metres under one kilometre ("320 m"), then
 * kilometres with one decimal ("1,2 km": comma in Romanian, point in English).
 */
object DistanceFormat {
    fun format(meters: Double, lang: String): String {
        val m = meters.coerceAtLeast(0.0)
        if (m < 100.0) return "${m.roundToInt()} m"
        val tens = (m / 10.0).roundToInt() * 10
        if (tens < 1000) return "$tens m"
        val tenths = (m / 100.0).roundToInt()
        val separator = if (lang == "en") "." else ","
        return "${tenths / 10}$separator${tenths % 10} km"
    }
}
