package ro.upb.traveler.features

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ro.upb.traveler.api.FeaturesDto
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.auth.EpochClock

/** The app asks `GET /features` every 60 seconds while it is on screen (US-14). */
const val FEATURE_POLL_INTERVAL_MS = 60_000L

/** While a feature is off the app asks more often, so that it comes back within a minute of the recovery. */
const val FEATURE_DEGRADED_POLL_INTERVAL_MS = 15_000L

/** This many calls in a row without an answer (network error or 5xx) make the app read the flags at once. */
const val FEATURE_FAILURES_BEFORE_REFRESH = 3

/** The `Retry-After` of a gated answer is kept between these limits; without the header the default is used. */
const val FEATURE_DEFAULT_RETRY_AFTER_S = 30L
const val FEATURE_MIN_RETRY_AFTER_S = 5L
const val FEATURE_MAX_RETRY_AFTER_S = 120L

/**
 * A good `/features` answer ends the local "calls fail" state only when the state is at least this old. An answer that
 * was read right after the 503 can still be the old one.
 */
const val FEATURE_LOCAL_HOLD_MS = 10_000L

internal const val FEATURES_PATH = "/features"

/** The `GET /features` call, as [FeatureFlags] uses it (a fake in the tests). */
fun interface FeatureBackend {
    suspend fun features(): FeaturesDto
}

class TouristFeatureBackend(private val api: TouristApi) : FeatureBackend {
    override suspend fun features() = api.features()
}

/** What the backend says about one feature. */
data class FeatureFlag(val enabled: Boolean = true, val reason: FeatureReason? = null)

/** A feature that this phone switched off because its calls fail: off until [retryAt], then one call may try again. */
data class LocalDisable(val since: Long, val retryAt: Long)

/** The state of all the flags. [revision] changes when a local state ends by time, so that watchers read it again. */
data class FeatureSnapshot(
    val server: Map<FeatureKey, FeatureFlag> = emptyMap(),
    val local: Map<FeatureKey, LocalDisable> = emptyMap(),
    val revision: Int = 0,
) {
    fun access(key: FeatureKey, now: Long): FeatureAccess {
        val flag = server[key]
        if (flag != null && !flag.enabled) return FeatureAccess.Disabled(flag.reason ?: FeatureReason.Unavailable)
        val blocked = local[key]?.let { now < it.retryAt } == true
        return if (blocked) FeatureAccess.Disabled(FeatureReason.Unavailable) else FeatureAccess.Enabled
    }

    fun anyDisabled(now: Long): Boolean = FeatureKey.entries.any { !access(it, now).isEnabled }
}

/**
 * Which entry points of the map are on: the camera button, the check-in shortcut and the check-in button of the card follow
 * [checkIn], the route button and panel follow [routes], the danger alerts (poll and warnings) follow [alerts].
 */
data class EntryPoints(val checkIn: Boolean = true, val routes: Boolean = true, val alerts: Boolean = true)

/**
 * Which features work, from two sources (US-14, AC-39):
 *
 * - The backend: [run] reads `GET /features` at once and then every 60 seconds (every 15 seconds while a feature is
 *   off), and the app is only asked to run it in the foreground. It also reads it right after a gated call answered 503
 *   `FEATURE_UNAVAILABLE` and after [FEATURE_FAILURES_BEFORE_REFRESH] failed calls in a row. If a read fails, the last answer stays.
 * - This phone: a gated call that answers 503 `FEATURE_UNAVAILABLE` ([featureUnavailable]) switches the feature off at once,
 *   without waiting for the next read. It comes back when `/features` says enabled (after [FEATURE_LOCAL_HOLD_MS]), or
 *   when the `Retry-After` has passed: then the entry points are enabled again, and the next good call ([callSucceeded])
 *   ends the state. A new 503 starts it again. The backend flag always wins: a feature that `/features` shows as off stays off.
 *
 * Only actions are gated. The local cache of the attractions and the route that was already made stay on screen whatever the
 * flags say. Nothing here signs the user out.
 */
class FeatureFlags(
    private val scope: CoroutineScope,
    private val backend: FeatureBackend,
    private val clock: EpochClock,
) : FeatureReporter {
    private val mutable = MutableStateFlow(FeatureSnapshot())
    private val failures = MutableStateFlow(0)
    private val reading = Mutex()

    val snapshot: StateFlow<FeatureSnapshot> = mutable.asStateFlow()

    fun access(key: FeatureKey): FeatureAccess = mutable.value.access(key, clock.nowMillis())

    fun isEnabled(key: FeatureKey): Boolean = access(key).isEnabled

    /** Why the feature is off, or null while it is on. */
    fun reason(key: FeatureKey): FeatureReason? = (access(key) as? FeatureAccess.Disabled)?.reason

    /** The access to [key] as it changes. */
    fun accessFlow(key: FeatureKey): Flow<FeatureAccess> = mutable.map { it.access(key, clock.nowMillis()) }.distinctUntilChanged()

    fun enabledFlow(key: FeatureKey): Flow<Boolean> = accessFlow(key).map { it.isEnabled }.distinctUntilChanged()

    fun entryPoints() = EntryPoints(isEnabled(FeatureKey.Checkin), isEnabled(FeatureKey.Routes), isEnabled(FeatureKey.Alerts))

    fun entryPointsFlow(): Flow<EntryPoints> = mutable.map { entryPoints() }.distinctUntilChanged()

    /** The features that are off now, for the banner. */
    fun disabled(): List<FeatureKey> = FeatureKey.entries.filter { !isEnabled(it) }

    /** Reads the flags now and then on the timer, until it is cancelled (the app runs it only in the foreground). */
    suspend fun run(): Nothing {
        while (true) {
            refresh()
            delay(if (mutable.value.anyDisabled(clock.nowMillis())) FEATURE_DEGRADED_POLL_INTERVAL_MS else FEATURE_POLL_INTERVAL_MS)
        }
    }

    /** One read of `GET /features`. False when it failed (the flags stay as they were). */
    suspend fun refresh(): Boolean = reading.withLock { read() }

    override fun featureUnavailable(feature: String?, retryAfterSeconds: Long?) {
        val key = FeatureKey.fromWire(feature)
        if (key != null) {
            val wait = (retryAfterSeconds ?: FEATURE_DEFAULT_RETRY_AFTER_S).coerceIn(FEATURE_MIN_RETRY_AFTER_S, FEATURE_MAX_RETRY_AFTER_S) * 1000
            val now = clock.nowMillis()
            mutable.update { it.copy(local = it.local + (key to LocalDisable(now, now + wait)), revision = it.revision + 1) }
            // When the wait is over the entry points are enabled again for one try; watchers read the state again.
            scope.launch {
                delay(wait)
                mutable.update { it.copy(revision = it.revision + 1) }
            }
        }
        readSoon()
    }

    override fun callFailed(path: String) {
        if (path == FEATURES_PATH) return
        if (failures.updateAndGet { it + 1 } >= FEATURE_FAILURES_BEFORE_REFRESH) {
            failures.value = 0
            readSoon()
        }
    }

    override fun callSucceeded(path: String) {
        if (path == FEATURES_PATH) return
        failures.value = 0
        val key = FeatureKey.forPath(path) ?: return
        val now = clock.nowMillis()
        mutable.update { snapshot ->
            val local = snapshot.local[key]
            if (local != null && now >= local.retryAt) snapshot.copy(local = snapshot.local - key, revision = snapshot.revision + 1) else snapshot
        }
    }

    private fun readSoon() {
        scope.launch {
            // A read that is already running is as good as this one.
            if (!reading.tryLock()) return@launch
            try {
                read()
            } finally {
                reading.unlock()
            }
        }
    }

    private suspend fun read(): Boolean {
        val answer = try {
            backend.features()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        val now = clock.nowMillis()
        mutable.update { snapshot ->
            val server = snapshot.server.toMutableMap()
            val local = snapshot.local.toMutableMap()
            for (flag in answer.flags) {
                val key = FeatureKey.fromWire(flag.key) ?: continue
                server[key] = FeatureFlag(flag.enabled, if (flag.enabled) null else FeatureReason.fromWire(flag.reason))
                val own = local[key]
                if (flag.enabled && own != null && now >= own.since + FEATURE_LOCAL_HOLD_MS) local.remove(key)
            }
            snapshot.copy(server = server, local = local, revision = snapshot.revision + 1)
        }
        return true
    }
}
