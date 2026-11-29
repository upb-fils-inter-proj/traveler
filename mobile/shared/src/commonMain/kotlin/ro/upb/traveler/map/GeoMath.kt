package ro.upb.traveler.map

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A point on the Earth, in degrees (WGS 84). */
data class GeoPoint(val latitude: Double, val longitude: Double)

/** Distances on the sphere. The phone computes them itself, so they work without the network. */
object GeoMath {
    /** Mean radius of the Earth. The haversine formula is about 0.3 % away from the distance on the ellipsoid that PostGIS uses. */
    const val EARTH_RADIUS_M = 6_371_008.8

    /** Great-circle distance between two points, in metres (haversine formula). */
    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = lat1.toRadians()
        val phi2 = lat2.toRadians()
        val dPhi = phi2 - phi1
        val dLambda = (lon2 - lon1).toRadians()
        val a = sin(dPhi / 2) * sin(dPhi / 2) + cos(phi1) * cos(phi2) * sin(dLambda / 2) * sin(dLambda / 2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun distanceM(from: GeoPoint, to: GeoPoint): Double = distanceM(from.latitude, from.longitude, to.latitude, to.longitude)

    /** The point [distanceM] metres from [from] in the direction [bearingDeg] (0 = north, clockwise). */
    fun destination(from: GeoPoint, bearingDeg: Double, distanceM: Double): GeoPoint {
        val delta = distanceM / EARTH_RADIUS_M
        val theta = bearingDeg.toRadians()
        val phi1 = from.latitude.toRadians()
        val lambda1 = from.longitude.toRadians()
        val phi2 = asin(sin(phi1) * cos(delta) + cos(phi1) * sin(delta) * cos(theta))
        val lambda2 = lambda1 + atan2(sin(theta) * sin(delta) * cos(phi1), cos(delta) - sin(phi1) * sin(phi2))
        return GeoPoint(phi2.toDegrees(), ((lambda2.toDegrees() + 540.0) % 360.0) - 180.0)
    }

    /** The ring of a circle of [radiusM] metres around [center], closed (the first point is repeated at the end). */
    fun circleRing(center: GeoPoint, radiusM: Double, steps: Int = 48): List<GeoPoint> {
        val ring = (0 until steps).map { destination(center, 360.0 * it / steps, radiusM) }
        return ring + ring.first()
    }

    private fun Double.toRadians() = this * PI / 180.0

    private fun Double.toDegrees() = this * 180.0 / PI
}
