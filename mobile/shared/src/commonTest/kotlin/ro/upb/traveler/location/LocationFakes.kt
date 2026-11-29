@file:OptIn(ExperimentalCoroutinesApi::class)

package ro.upb.traveler.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import ro.upb.traveler.auth.EpochClock
import ro.upb.traveler.map.GeoPoint

const val BASE_TIME_MS = 1_000_000_000_000L

/** A wall clock that follows the virtual time of the test, so that fix times and delays agree. */
fun TestScope.testClock() = EpochClock { BASE_TIME_MS + testScheduler.currentTime }

/** Moves the virtual time by [ms] and runs everything that is due at the end of it. */
fun TestScope.advance(ms: Long) {
    advanceTimeBy(ms)
    runCurrent()
}

/** A fix of the phone at [point], taken now (at the time of the test clock) unless [timeMillis] says otherwise. */
fun TestScope.fix(point: GeoPoint, accuracyM: Float? = 5f, timeMillis: Long = testClock().nowMillis()) =
    UserLocation(point.latitude, point.longitude, accuracyM, timeMillis)

/** A platform that records how it is asked and lets the test deliver fixes. */
class FakeLocationSource(permission: LocationPermission = LocationPermission.Granted) : LocationSource {
    val permissionFlow = MutableStateFlow(permission)
    override val permission: StateFlow<LocationPermission> = permissionFlow

    /** Every request of the tracker, in order (a changed mode makes a new one). */
    val requests = mutableListOf<SamplingRequest>()
    var stops = 0
    var running = false
        private set
    private var listener: FixListener? = null

    override fun requestPermission() = Unit

    override fun openSettings() = Unit

    override fun start(request: SamplingRequest, listener: FixListener) {
        requests += request
        this.listener = listener
        running = true
    }

    override fun stop() {
        stops++
        running = false
        listener = null
    }

    fun deliver(fix: UserLocation) {
        listener?.onFix(fix)
    }

    fun deliverCached(fix: UserLocation) {
        listener?.onCachedFix(fix)
    }
}
