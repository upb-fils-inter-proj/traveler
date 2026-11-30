package ro.upb.traveler.scan

import ro.upb.traveler.location.UserLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class LocationGateTest {
    private val now = 1_000_000_000_000L

    private fun fix(accuracy: Float? = 8f, age: Long = 1_000L) = UserLocation(45.36, 25.54, accuracy, now - age)

    @Test
    fun noFix() = assertEquals(LocationGate.NoFix, locationGate(null, now))

    @Test
    fun freshAndAccurateIsReady() {
        val gate = locationGate(fix(), now)
        assertIs<LocationGate.Ready>(gate)
        assertEquals(fix(), gate.fix)
    }

    @Test
    fun theLimitsAreInclusive() {
        assertIs<LocationGate.Ready>(locationGate(fix(accuracy = 50f, age = MAX_FIX_AGE_MS), now))
    }

    @Test
    fun anOldFixIsStale() = assertEquals(LocationGate.Stale, locationGate(fix(age = MAX_FIX_AGE_MS + 1), now))

    @Test
    fun aFixFromTheFutureIsStale() = assertEquals(LocationGate.Stale, locationGate(fix(age = -(MAX_FIX_AGE_MS + 1)), now))

    @Test
    fun anInaccurateFixIsWeak() = assertEquals(LocationGate.Weak, locationGate(fix(accuracy = 50.1f), now))

    @Test
    fun anUnknownAccuracyIsWeak() = assertEquals(LocationGate.Weak, locationGate(fix(accuracy = null), now))

    @Test
    fun staleIsReportedBeforeWeak() = assertEquals(LocationGate.Stale, locationGate(fix(accuracy = 500f, age = 60_000), now))
}
