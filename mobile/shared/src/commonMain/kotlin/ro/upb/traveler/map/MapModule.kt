package ro.upb.traveler.map

import androidx.compose.ui.text.intl.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import ro.upb.traveler.features.FeatureFlags
import ro.upb.traveler.features.FeatureKey
import ro.upb.traveler.features.TouristFeatureBackend
import ro.upb.traveler.alerts.AlertCenter
import ro.upb.traveler.alerts.AlertPoller
import ro.upb.traveler.alerts.PushMessageHandler
import ro.upb.traveler.alerts.alertBackend
import ro.upb.traveler.api.TouristApi
import ro.upb.traveler.data.AlertCursorStore
import ro.upb.traveler.push.GrantedPushPermission
import ro.upb.traveler.push.PushPermission
import ro.upb.traveler.push.PushPermissionPrompt
import ro.upb.traveler.push.PushRegistrar
import ro.upb.traveler.push.PushTokens
import ro.upb.traveler.push.TouristDeviceTokenBackend
import ro.upb.traveler.push.createPushRegistrar
import ro.upb.traveler.data.AttractionCache
import ro.upb.traveler.data.CatalogueSync
import ro.upb.traveler.data.DatabaseDriverFactory
import ro.upb.traveler.data.FirstRunCoordinator
import ro.upb.traveler.data.PhotoStore
import ro.upb.traveler.data.SyncResult
import ro.upb.traveler.data.TilePrefetcher
import ro.upb.traveler.data.createDatabase
import ro.upb.traveler.db.TravelerDatabase
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.filterNotNull
import ro.upb.traveler.auth.EpochClock
import ro.upb.traveler.auth.SystemEpochClock
import ro.upb.traveler.data.RouteStore
import ro.upb.traveler.location.GpsState
import ro.upb.traveler.location.LocationFeedback
import ro.upb.traveler.location.LocationSettings
import ro.upb.traveler.location.LocationTracker
import ro.upb.traveler.location.LocationUploader
import ro.upb.traveler.route.RouteController
import ro.upb.traveler.route.TouristRouteBackend
import ro.upb.traveler.scan.CheckIn
import ro.upb.traveler.scan.PointsBalance

/**
 * What each platform gives to the map: the SQLite driver, the position of the phone, the push provider (Firebase on
 * Android when the app is built with a `google-services.json`, none otherwise and on iOS, see [PushRegistrar]) and the
 * permission to show notifications.
 */
class MapPlatform(
    val databaseDriverFactory: DatabaseDriverFactory,
    val locationTracker: LocationTracker,
    val push: PushRegistrar = createPushRegistrar(),
    val pushPermission: PushPermission = GrantedPushPermission,
) {
    /** One database for the whole process. */
    val database: TravelerDatabase by lazy { createDatabase(databaseDriverFactory) }
}

/** `ro` or `en`: the language of the texts of the catalogue. Romanian is the default, as in the resources. */
fun apiLanguage(): String = if (Locale.current.language == "en") "en" else "ro"

/**
 * Everything the map screen needs for one signed-in user: the cache of the catalogue, the sync, the photos, the
 * first-run flow and the proximity monitor. The screen only reads from it.
 */
class MapModule(
    api: TouristApi,
    platform: MapPlatform,
    userId: String,
    scope: CoroutineScope,
    tiles: TilePrefetcher? = SinaiaTilePrefetcher(),
    private val language: () -> String = ::apiLanguage,
    clock: EpochClock = SystemEpochClock,
    locationSettings: LocationSettings = LocationSettings(),
) {
    val cache = AttractionCache(platform.database)
    val tracker: LocationTracker = platform.locationTracker
    val photos = PhotoStore(api, cache)
    val proximity = ProximityMonitor()

    /** The balance after the last check-in of this run, for the profile tab. */
    val points = PointsBalance()

    private val uploader = LocationUploader(api::reportLocation, clock, locationSettings)

    /** The banner on top of the map (GPS and server problems) and the dimmed state of the dot. */
    val feedback = LocationFeedback(scope, tracker.gpsIssue, uploader.serverFailing, locationSettings)

    private val sync = CatalogueSync(api, cache, userId, language)

    /**
     * Which features work: read from `GET /features` and from what the calls of this user find out. Only the actions are
     * gated, the cache of the catalogue and the route that is on screen stay as they are.
     */
    val features = FeatureFlags(scope, TouristFeatureBackend(api), SystemEpochClock).also { api.reportFeaturesTo(it) }

    /** The active recommended route: restored from the database, kept up to date after each check-in. */
    val routes = RouteController(
        scope = scope,
        backend = TouristRouteBackend(api),
        store = RouteStore(platform.database),
        userId = userId,
        clock = SystemEpochClock,
        location = { tracker.location.value },
        language = language,
    )

    /**
     * The danger alerts: the poll every 15 seconds during a route, and the push messages, end in [alerts]. A new alert
     * shows a warning, syncs the catalogue (the cache gets the `dangerFlag`, so the map draws the red area) and reads
     * the route again (the stop shows as done or awarded).
     */
    val alerts = AlertCenter(sync = { sync.sync() }, refreshRoute = { routes.sync() })

    val alertPoller = AlertPoller(
        backend = api.alertBackend(),
        cursor = AlertCursorStore(platform.database),
        userId = userId,
        center = alerts,
        // No route key while the alerts are switched off: the poll pauses, and starts again by itself.
        routeKey = combine(routes.state.map { it.route?.id }, features.enabledFlow(FeatureKey.Alerts)) { id, on -> id.takeIf { on } },
        onNoRoute = { routes.sync() },
        enabled = { features.isEnabled(FeatureKey.Alerts) },
    )

    /** For the push service of the platform, through [ro.upb.traveler.alerts.PushDispatcher]. */
    val pushHandler = PushMessageHandler(alertPoller, alerts)

    /** The push token of this phone on the backend (it does nothing while there is no push provider). */
    val pushTokens = PushTokens(TouristDeviceTokenBackend(api), platform.push, scope, platform.pushPermission)

    /** The explanation before the system dialog of the notification permission, shown when a route is started. */
    val pushPrompt = PushPermissionPrompt(platform.pushPermission)

    /**
     * The check-in of the scan screen: it marks the attraction claimed in [cache] and starts a sync, which redraws the
     * pin. The claim also goes to [routes], which counts the stops left and shows the completion.
     */
    val checkIn = CheckIn(api, cache, points, scope, sync = { sync.sync() }, onClaimed = routes::onClaimed)

    /** Sign-out: nothing of the alerts stays for the next user. */
    fun clearAlerts() {
        alerts.clear()
        alertPoller.clear()
    }

    /** An attraction of the cache with its texts in the current language, or null. */
    fun attraction(id: String): MapAttraction? = cache.attraction(id)?.toMapAttraction(language())

    /** True when the app starts without a catalogue of this user (first start, or another user signed in): the progress screen comes first. */
    val firstRunNeeded: Boolean = FirstRunCoordinator.isNeeded(cache, userId)

    val firstRun = FirstRunCoordinator(scope, sync = { sync.sync() }, tiles = tiles)

    /**
     * Asks for catalogue changes every minute until it is cancelled (the screen runs it only while the app is in
     * the foreground, and again from the start when it comes back). New photos are downloaded after each change.
     */
    suspend fun pollCatalogue(): Nothing = coroutineScope {
        launch { prefetchPhotos() }
        sync.pollForever { result -> if (result is SyncResult.Updated) launch { prefetchPhotos() } }
    }

    /**
     * Runs the location tracking until it is cancelled. The app runs it for every tab, only while it is in the
     * foreground (`repeatOnLifecycle(STARTED)` in `MainContent`): it starts the tracker, sends the latest position to
     * the backend at most every 5 s, tells the tracker which attractions need the precise GPS, and stops everything
     * when the app goes to the background.
     */
    suspend fun runLocation(): Nothing = coroutineScope {
        launch {
            cache.observeAttractions().collect { rows ->
                tracker.setPrecisionTargets(rows.map { it.toMapAttraction("ro") }.filter { it.canCheckIn }.map { it.position })
            }
        }
        launch {
            // A position that is shown but not a live fix (the state is LOST) is not sent.
            tracker.location.filterNotNull().collect { fix -> if (tracker.gpsState.value != GpsState.LOST) uploader.offer(fix) }
        }
        launch { uploader.run() }
        tracker.start()
        try {
            awaitCancellation()
        } finally {
            // In this order: a banner that disappears because of the stop is not a recovery.
            feedback.reset()
            tracker.stop()
            uploader.reset()
        }
    }

    private suspend fun prefetchPhotos() = photos.prefetch(cache.attractions().mapNotNull { it.photo_key })
}
