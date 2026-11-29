package ro.upb.traveler.map

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeoMathTest {
    private fun assertNear(expected: Double, actual: Double, tolerance: Double) =
        assertTrue(abs(expected - actual) <= tolerance, "expected $expected within $tolerance but was $actual")

    @Test
    fun samePointIsZero() {
        assertEquals(0.0, GeoMath.distanceM(45.36, 25.54, 45.36, 25.54))
    }

    @Test
    fun pelesToTheMonasteryIsAbout775Metres() {
        // The coordinates of the backend tests; PostGIS answers about 775 m on the ellipsoid. The sphere is within 0.5 %.
        val d = GeoMath.distanceM(45.3599, 25.5427, 45.3540, 25.5480)
        assertNear(775.0, d, 775.0 * 0.005)
    }

    @Test
    fun oneDegreeOfLongitudeAtTheEquatorIs111Km() {
        assertNear(111_195.0, GeoMath.distanceM(0.0, 0.0, 0.0, 1.0), 1.0)
    }

    @Test
    fun parisToLondonIs343Km() {
        assertNear(343_556.0, GeoMath.distanceM(48.8566, 2.3522, 51.5074, -0.1278), 100.0)
    }

    @Test
    fun distanceIsSymmetric() {
        val a = GeoPoint(45.3599, 25.5427)
        val b = GeoPoint(45.3540, 25.5480)
        assertEquals(GeoMath.distanceM(a, b), GeoMath.distanceM(b, a))
    }

    @Test
    fun destinationIsTheRequestedDistanceAway() {
        val center = GeoPoint(45.36, 25.54)
        for (bearing in listOf(0.0, 45.0, 90.0, 200.0, 315.0)) {
            val moved = GeoMath.destination(center, bearing, 120.0)
            assertNear(120.0, GeoMath.distanceM(center, moved), 0.01)
        }
    }

    @Test
    fun circleRingIsClosedAndEveryPointIsOnTheRadius() {
        val center = GeoPoint(45.35, 25.55)
        val ring = GeoMath.circleRing(center, 100.0, steps = 24)

        assertEquals(25, ring.size)
        assertEquals(ring.first(), ring.last())
        ring.forEach { assertNear(100.0, GeoMath.distanceM(center, it), 0.01) }
    }
}
