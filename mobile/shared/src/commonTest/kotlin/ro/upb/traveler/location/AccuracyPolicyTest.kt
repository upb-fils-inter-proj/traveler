package ro.upb.traveler.location

import ro.upb.traveler.map.MapFixtures
import kotlin.test.Test
import kotlin.test.assertEquals

class AccuracyPolicyTest {
    private val policy = AccuracyPolicy()
    private val target = MapFixtures.northOfPeles(0.0)

    @Test
    fun cheapWithoutAPositionOrTargets() {
        assertEquals(AccuracyMode.Balanced, policy.next(AccuracyMode.Balanced, null, listOf(target), false))
        assertEquals(AccuracyMode.Balanced, policy.next(AccuracyMode.High, MapFixtures.northOfPeles(10.0), emptyList(), false))
    }

    @Test
    fun usesTheNearestTarget() {
        val far = MapFixtures.northOfPeles(5_000.0)
        val near = MapFixtures.northOfPeles(120.0)
        assertEquals(AccuracyMode.High, policy.next(AccuracyMode.Balanced, near, listOf(far, target), false))
        assertEquals(AccuracyMode.Balanced, policy.next(AccuracyMode.Balanced, MapFixtures.northOfPeles(1_000.0), listOf(far, target), false))
    }

    @Test
    fun theRadiiAreConfigurable() {
        val wide = AccuracyPolicy(LocationSettings(preciseRadiusM = 500.0, preciseReleaseM = 600.0))
        assertEquals(AccuracyMode.High, wide.next(AccuracyMode.Balanced, MapFixtures.northOfPeles(450.0), listOf(target), false))
        assertEquals(AccuracyMode.Balanced, policy.next(AccuracyMode.Balanced, MapFixtures.northOfPeles(450.0), listOf(target), false))
    }

    @Test
    fun theScannerWinsOverDistance() {
        assertEquals(AccuracyMode.High, policy.next(AccuracyMode.Balanced, null, emptyList(), true))
    }
}
