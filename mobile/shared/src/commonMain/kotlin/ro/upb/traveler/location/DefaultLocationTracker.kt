package ro.upb.traveler.location

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import ro.upb.traveler.auth.EpochClock
import ro.upb.traveler.auth.SystemEpochClock
import ro.upb.traveler.map.GeoPoint

/**
 * [LocationTracker] for both platforms: the fixes of a [LocationSource] become [location] (the last known position),
 * [gpsState] and [checkInAllowed].
 *
 * - **State.** [GpsState.OK] while the newest fix is accurate to [LocationSettings.weakAccuracyM]; [GpsState.WEAK] when
 *   it is less accurate; [GpsState.LOST] when no fix came for [LocationSettings.lostAfterMs] (5 s), which a watchdog
 *   notices without any new fix. [location] is never cleared: the last known position stays on the map.
 * - **"Updates at least every 5 s".** The platform is asked for a fix every [LocationSettings.sampleIntervalMs] (2 s)
 *   with no distance filter, so the state is re-evaluated by a fix or by the watchdog at least every 5 s. The 10 m
 *   distance filter is applied to the uploads, not to the platform (see [LocationSettings.distanceFilterM]).
 * - **Accuracy mode.** [AccuracyPolicy] picks GPS or the cheap mode from the distance to the attractions and from
 *   the scanner; the source is asked again when it changes.
 * - **Lifecycle.** Nothing runs between [stop] and [start], or without the permission: no request to the platform, no
 *   timer.
 *
 * Everything runs on the thread of [scope] (the main thread in the app).
 */
class DefaultLocationTracker(
    private val source: LocationSource,
    private val scope: CoroutineScope,
    private val clock: EpochClock = SystemEpochClock,
    val settings: LocationSettings = LocationSettings(),
) : LocationTracker {
    private val policy = AccuracyPolicy(settings)
    private val mutableLocation = MutableStateFlow<UserLocation?>(null)
    private val mutableState = MutableStateFlow(GpsState.LOST)
    private val mutableAllowed = MutableStateFlow(false)
    private val mutableIssue = MutableStateFlow(GpsIssue.None)
    private val mutableMode = MutableStateFlow(AccuracyMode.Balanced)
    private val wanted = MutableStateFlow(false)

    /** True between the start of the updates and their end, and only with the permission. */
    private var running = false

    /** False until the first fix or the first 5 s without one: before that nobody was told anything. */
    private var signalChecked = false
    private var watchdog: Job? = null
    private var targets: List<GeoPoint> = emptyList()
    private var scannerOpen = false

    override val permission: StateFlow<LocationPermission> get() = source.permission
    override val location: StateFlow<UserLocation?> = mutableLocation.asStateFlow()
    override val gpsState: StateFlow<GpsState> = mutableState.asStateFlow()
    override val checkInAllowed: StateFlow<Boolean> = mutableAllowed.asStateFlow()
    override val gpsIssue: StateFlow<GpsIssue> = mutableIssue.asStateFlow()
    override val accuracyMode: StateFlow<AccuracyMode> = mutableMode.asStateFlow()

    private val listener = object : FixListener {
        override fun onFix(fix: UserLocation) = this@DefaultLocationTracker.onFix(fix)

        override fun onCachedFix(fix: UserLocation) {
            // Shown at once, before the first real fix. It is not a signal: the state stays as it is.
            if (mutableLocation.value == null) mutableLocation.value = fix
        }
    }

    init {
        // The updates run while the app wants them and the permission is granted, and stop when the user takes it away.
        scope.launch {
            combine(wanted, source.permission) { w, p -> w && p == LocationPermission.Granted }
                .collect { if (it) begin() else end() }
        }
    }

    override fun requestPermission() = source.requestPermission()

    override fun openSettings() = source.openSettings()

    override fun start() {
        wanted.value = true
    }

    override fun stop() {
        wanted.value = false
    }

    override fun setPrecisionTargets(targets: List<GeoPoint>) {
        this.targets = targets
        updateMode()
    }

    override fun setScannerOpen(open: Boolean) {
        scannerOpen = open
        updateMode()
    }

    private fun begin() {
        if (running) return
        running = true
        signalChecked = false
        publish(GpsState.LOST)
        mutableMode.value = policy.next(AccuracyMode.Balanced, mutableLocation.value?.toGeoPoint(), targets, scannerOpen)
        source.start(settings.request(mutableMode.value), listener)
        armWatchdog()
    }

    private fun end() {
        if (!running) return
        running = false
        watchdog?.cancel()
        source.stop()
        signalChecked = false
        publish(GpsState.LOST)
    }

    private fun onFix(fix: UserLocation) {
        if (!running) return
        signalChecked = true
        // The state first, then the position: whoever sees the new position sees its state.
        publish(if ((fix.accuracyM ?: 0f) > settings.weakAccuracyM) GpsState.WEAK else GpsState.OK)
        mutableLocation.value = fix
        armWatchdog()
        updateMode()
    }

    /** One timer, restarted by every fix: it fires [LocationSettings.lostAfterMs] after the last one. */
    private fun armWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch {
            delay(settings.lostAfterMs)
            signalChecked = true
            publish(GpsState.LOST)
        }
    }

    private fun updateMode() {
        if (!running) return
        val next = policy.next(mutableMode.value, mutableLocation.value?.toGeoPoint(), targets, scannerOpen)
        if (next == mutableMode.value) return
        mutableMode.value = next
        source.start(settings.request(next), listener)
        publish(mutableState.value)
    }

    private fun publish(state: GpsState) {
        mutableState.value = state
        mutableAllowed.value = running && state == GpsState.OK
        // A weak fix is expected from the cheap mode, so only the precise mode tells the user about it.
        mutableIssue.value = when {
            !running || !signalChecked -> GpsIssue.None
            state == GpsState.LOST -> GpsIssue.Lost
            state == GpsState.WEAK && mutableMode.value == AccuracyMode.High -> GpsIssue.Weak
            else -> GpsIssue.None
        }
    }

    private fun UserLocation.toGeoPoint() = GeoPoint(latitude, longitude)
}

/** The tracker of the app: it runs on the main thread (the platform callbacks arrive there). */
fun createLocationTracker(source: LocationSource): LocationTracker = DefaultLocationTracker(source, MainScope())
