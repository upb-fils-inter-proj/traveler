package ro.upb.traveler.map

import ro.upb.traveler.map.MapFixtures.attraction
import ro.upb.traveler.map.MapFixtures.northOfPeles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProximityMonitorTest {
    private val monitor = ProximityMonitor()
    private val catalogue = listOf(MapFixtures.peles)

    @Test
    fun enteringAndLeavingThe50MetreCircle() {
        assertNull(monitor.update(northOfPeles(120.0), catalogue))
        assertNull(monitor.update(northOfPeles(51.0), catalogue))

        val entered = monitor.update(northOfPeles(49.0), catalogue)
        assertEquals("peles", entered?.attraction?.id)
        assertTrue(entered!!.distanceM in 48.9..49.1)
        assertEquals(entered, monitor.nearby.value)

        // Still inside while walking closer, then out again.
        assertEquals("peles", monitor.update(northOfPeles(10.0), catalogue)?.attraction?.id)
        assertNull(monitor.update(northOfPeles(51.0), catalogue))
        assertNull(monitor.nearby.value)
    }

    @Test
    fun exactlyAtTheRadiusCounts() {
        val atRadius = ProximityMonitor.nearest(northOfPeles(50.0), catalogue, radiusM = 50.0001)
        assertEquals("peles", atRadius?.attraction?.id)
    }

    @Test
    fun claimedAttractionsAreIgnored() {
        assertNull(monitor.update(northOfPeles(5.0), listOf(attraction("a", claimed = true))))
    }

    @Test
    fun closedAttractionsAreIgnored() {
        assertNull(monitor.update(northOfPeles(5.0), listOf(attraction("a", open = false))))
    }

    @Test
    fun dangerousAttractionsAreIgnored() {
        assertNull(monitor.update(northOfPeles(5.0), listOf(attraction("a", danger = true))))
    }

    @Test
    fun theNearestOfSeveralWins() {
        val near = attraction("near", latitude = MapFixtures.northOfPeles(20.0).latitude)
        val far = attraction("far", latitude = MapFixtures.northOfPeles(40.0).latitude)
        val ignored = attraction("claimed-but-nearest", claimed = true)

        val result = monitor.update(GeoPoint(MapFixtures.PELES_LAT, MapFixtures.PELES_LON), listOf(far, ignored, near))

        assertEquals("near", result?.attraction?.id)
    }

    @Test
    fun noPositionClearsTheState() {
        monitor.update(northOfPeles(5.0), catalogue)
        assertNull(monitor.update(null, catalogue))
        assertNull(monitor.nearby.value)
    }

    @Test
    fun aNewCatalogueUpdatesTheResult() {
        val position = northOfPeles(5.0)
        assertEquals("peles", monitor.update(position, catalogue)?.attraction?.id)
        // The user checked in (US-06): the next sync brings claimed = true and the shortcut disappears.
        assertNull(monitor.update(position, listOf(attraction("peles", claimed = true))))
    }

    @Test
    fun nothingToFindInAnEmptyCatalogue() {
        assertNull(monitor.update(northOfPeles(5.0), emptyList()))
    }
}
