# mobile

Traveler mobile app for tourists.

Its backend is [`tourist-backend/`](../tourist-backend). Tourists sign in
through the Traveler app OIDC application in authentik.

The app has the sign-in, the bottom bar, the map of Sinaia with the attractions
(see [Map](#map)), the location tracking with its GPS states (see [Location](#location)),
the QR check-in (see [Check-in](#check-in-qr-scan)), the recommended route (see
[Recommended route](#recommended-route)), the danger alerts, the feature flags that
disable a failing feature (see [Feature flags](#feature-flags)), the profile form, the
Profile tab with "Your data" (see [Profile](#profile) and
[Your data (GDPR)](#your-data-gdpr)), the reward marketplace with the vouchers and
their QR code (see [Marketplace and vouchers](#marketplace-and-vouchers)) and the
local database.

## Stack

Kotlin Multiplatform with Compose Multiplatform (one UI for Android and iOS),
Navigation Compose, [MapLibre Compose](https://github.com/maplibre/maplibre-compose)
for the map, SQLDelight for the local cache, and CameraX with ML Kit (Android) or
AVFoundation (iOS) for the QR scanner. The versions are in
[`gradle/libs.versions.toml`](gradle/libs.versions.toml).

- App id and package: `ro.upb.traveler`
- Android: minSdk 29 (Android 10), compileSdk 37
- iOS: deployment target 15.5 (the minimum of the MapLibre binding)
- Texts: Romanian (default) and English, in
  `shared/src/commonMain/composeResources/values` and `values-en`

## Requirements

- JDK 21
- Android SDK with platform `android-37.0` (Android Studio installs it; on the
  command line use `sdkmanager "platforms;android-37.0"`). Point Gradle at the
  SDK with `ANDROID_HOME` or a git-ignored `mobile/local.properties`:
  `sdk.dir=/path/to/Android/Sdk`
- iOS only: a Mac with Xcode 16 or newer. Linux and Windows cannot build the iOS
  targets. Gradle skips them there, so the Android build and the tests work on
  any system.

## Build and run

From this folder:

```sh
./gradlew assembleDebug     # debug APK: androidApp/build/outputs/apk/debug
./gradlew allTests          # unit tests (on Linux: the Android host tests)
./gradlew lint              # Android lint
```

Android: open `mobile/` in Android Studio and run the `androidApp`
configuration, or install the APK on a device or emulator:
`./gradlew :androidApp:installDebug`.

iOS: build on a Mac. Open `iosApp/iosApp.xcodeproj` in Xcode and run the
`iosApp` scheme on a simulator. Xcode calls Gradle to build the shared
framework. To sign for a real device, put your Apple team id in
`iosApp/Configuration/Config.xcconfig` (`TEAM_ID`). From the command line:

```sh
cd iosApp
xcodebuild -project iosApp.xcodeproj -scheme iosApp -configuration Debug \
  -sdk iphonesimulator -arch arm64 CODE_SIGNING_ALLOWED=NO build
```

## Layout

| Path | Content |
| ---- | ------- |
| `shared/` | Kotlin Multiplatform module with the UI, navigation, map and database |
| `shared/src/commonMain` | Code for both platforms: `App.kt`, `navigation/`, `ui/`, `map/`, `location/` (GPS state, upload, banners), `scan/`, `route/`, `alerts/`, `features/`, `market/`, `profile/`, `privacy/`, `auth/`, `api/`, `data/`, the SQLDelight schema in `sqldelight/` and the texts in `composeResources/` |
| `shared/src/androidMain`, `iosMain` | Platform code: database drivers, token storage, browser sessions, network checks, location trackers, the QR scanner views, the file saver and the iOS entry point |
| `shared/src/commonTest`, `androidHostTest` | Unit tests (the database tests use an in-memory SQLite) |
| `androidApp/` | Android application: manifest, icons and `MainActivity` |
| `iosApp/` | Xcode project with the SwiftUI shell that hosts the shared Compose UI |

## Your data (GDPR)

The Profile tab ends with the area "Your data" (`ui/PrivacyScreens.kt`, logic in
`shared/src/commonMain/kotlin/ro/upb/traveler/privacy`, calls in `api/PrivacyApi.kt`).
It has a short text on what the app stores (name, surname, phone, age
confirmation, claims and positions; positions are deleted after 30 days) and two
actions. Texts are in Romanian and English.

- **Download a copy of my data.** `POST /me/export` starts an export. The app
  reads `GET /me/exports` and shows the status of the newest one (queued,
  running, ready, failed, expired) in a live region for screen readers. While one
  is queued or running and the screen is visible, it asks again every 10 s; it
  stops when the export is ready or failed, and when the screen is hidden. When
  ready, the screen says "available until ..." (UTC, from `expiresAt`; the file is
  kept 7 days) and "Save the file" downloads `GET /me/exports/{id}/file` with the
  Bearer token (the path is built from the id, the `downloadUrl` is not followed)
  and gives it to `FileSaver` as `traveler-data-<date>.json`.
  - Android: `PlatformFileSaver` uses the Storage Access Framework
    (`ACTION_CREATE_DOCUMENT`). It needs no permission, no `FileProvider` and
    leaves no copy of the personal data in the cache of the app; the user picks
    the place.
  - iOS: `UIActivityViewController` (share sheet with "Save to Files").
- **Delete my account.** A dialog explains that the account is deactivated at
  once and that profile, points, claims, vouchers and position history are
  deleted for good within 30 days (vouchers and points are lost). The delete
  button stays off until the user types the word `ȘTERGE` (RO) or `DELETE`
  (EN); case, spaces and diacritics do not matter. Then `DELETE /me` is called
  and `AuthManager` signs out locally (same code as the Sign out button: token
  revocation, token wipe, profile and export state cleared). A final screen
  shows the date from `deletionScheduledFor` and says that the user can sign in
  again before it. If that sign-in ends with "account deactivated" (403), the
  login screen offers "Cancel the account deletion", which calls
  `POST /me/deletion/cancel` with the token of that sign-in (kept in memory for
  this one call). If the backend answers 404 or 501 (or refuses), the option is
  hidden and not offered again until the app restarts.

## Map

The map uses vector tiles of OpenStreetMap data from
[OpenFreeMap](https://openfreemap.org) (style `liberty`). It needs no API key
and allows use in apps. The tile server of openstreetmap.org is not used,
because its usage policy forbids app traffic. The map shows the attribution
"© OpenStreetMap contributors" and the attribution button of the style. It
starts over Sinaia (45.3500 N, 25.5500 E, zoom 14), see
`shared/src/commonMain/kotlin/ro/upb/traveler/map/MapConfig.kt`.

To use another style (for example MapTiler or a self-hosted one), set its URL
when you build. The value is compiled into the app:

```sh
./gradlew assembleDebug -Ptraveler.mapStyleUrl=https://example.com/style.json
# or
TRAVELER_MAP_STYLE_URL=https://example.com/style.json ./gradlew assembleDebug
```

Or put `traveler.mapStyleUrl=...` in `~/.gradle/gradle.properties`. Keep the
attribution of the new provider visible. Do not put an API key in a file that is
committed.

### Attractions on the map

The map screen (`ui/MapScreen.kt`) shows every attraction of the catalogue as soon as
it opens, from the local database, then keeps it up to date.

- **Markers** (`ui/MapLayers.kt`, `map/MapAttraction.kt`): unclaimed places are
  hollow blue rings, claimed ones solid green, closed ones grey, the one within
  50 m of the user orange with a halo, and dangerous ones red. A dangerous
  attraction also has a red circle with its danger radius. The user is a point in
  the accent colour of the app. `markerKind` decides the kind (danger first, then
  highlight, claimed, closed).
- **Catalogue sync** (`data/CatalogueSync.kt`): `GET /attractions?lang=&version=`
  with the stored version. 304 keeps the cache, 200 replaces it, an error keeps it.
  It runs when the map opens and then every 20 seconds (a conditional request: 304 with no body when nothing changed) while the app is in the
  foreground (it stops in the background and runs again when the app returns). The
  backend version depends on the language and on the claims of the user, so the
  cache remembers both. A cache of another user or language is never used for a
  `version`, and the cache is emptied at sign-out.
- **Card**: a tap on a marker opens a card with the photo, description, points and
  distance. The data is in memory (from the database), so the card does not wait for
  the network. The distance is the haversine distance from the last position.
- **Check-in shortcut**: `map/ProximityMonitor.kt` compares the position of the user
  with the cached attractions that are open, not claimed and not dangerous. Within
  50 m the marker is highlighted and a "Check-in" button opens the scan screen
  (`scan?attractionId=...`) with the attraction preselected. It uses no network, so it
  works offline. It uses no position unless check-in is allowed (a fresh fix that is accurate to 50 m, see [Location](#location)), because a
  coarse position can be far from the real one. The scan is described in [Check-in](#check-in-qr-scan).

### Location

The position is tracked by `location/DefaultLocationTracker.kt` for the whole app, not only for the map: `MapModule.runLocation`
runs from `MainContent` inside `repeatOnLifecycle(STARTED)`, so tracking runs while the app is in the foreground on any tab
and stops in the background (FR-07, battery). It starts again on resume. The map reads the state:
`LocationTracker.location` (last fix with accuracy and time), `gpsState`, `gpsIssue`, `checkInAllowed` and `accuracyMode`.
Everything added by US-03 has a default in the interface, so a fake tracker in another feature's tests still compiles.
`setScannerOpen(true)` is for the scanner (US-06): it forces the precise mode while the scanner is open. The scan screen calls it
and reads `checkInAllowed`: while the state is WEAK or LOST a scanned code is not sent as a claim.

The platform part is a `LocationSource` that only gives the permission and raw fixes: `AndroidLocationTracker`
(`LocationManager`: the app does not depend on Google Play services, which `FusedLocationProviderClient` needs, and nothing
new has to be locked and scanned) and `IosLocationTracker` (`CLLocationManager`, "when in use").

**GPS state.** `OK`: a fix arrived in the last 5 s with accuracy 50 m or better. `WEAK`: accuracy worse than 50 m. `LOST`: no
fix for 5 s, noticed by a watchdog that every fix restarts. The last fix is never cleared: the map keeps drawing the last known
position, dimmed (no halo, faded) while the state is `LOST` or `WEAK`. `checkInAllowed` is true only in `OK` (so only with a
fresh, accurate fix). The proximity highlight and the check-in shortcut use it. A cached position that the system hands over at
start is shown, but does not count as a signal.

**"Updates at least every 5 s".** The distance filter can silence the platform for a user who stands still, so the app does not
count on the platform alone: the state is re-evaluated by every fix and by the watchdog 5 s after the last one, and the platform
is asked for a fix every 2 s. The point on the map therefore moves with each fix and the app always knows within 5 s whether the
signal is there.

**Banners** (`ui/LocationBannerView.kt`, accessible live regions, Romanian and English): red "GPS signal lost" within 5 s,
orange "weak GPS", red "could not send your position" within 5 s of a failed upload (it is cleared on the next success). When the
last problem ends, every old banner is replaced by a green "location updated" for 2 s. Lost GPS wins over a server error, which
wins over a weak GPS. No banner shows without the permission or while the app is in the background.

**Upload** (`location/LocationUploader.kt`, `TouristApi.reportLocation`, `POST /me/location`): at most one request every 5 s, and
only the latest fix (a slow server never builds a queue). A fix is sent after the user moved 10 m from the last sent one, or after
60 s of standing still (the backend keeps a position for 10 minutes). 5xx or no network (or no answer in 4 s): banner at once,
the latest fix is tried again on the next 5 s tick. 400 (`recordedAt` more than 2 minutes ahead or more than 10 minutes old): the
fix is dropped, no banner. 429: nothing is sent for 10 s, no banner.

**Battery strategy (US-03.4, NFR C-03: at most 15 % per hour).** All values are in `LocationSettings` (the 5 s interval, the 10 m
filter, the 5 s watchdog, the 50 m accuracy, the 200 m radius, the timings); pass another instance to
`DefaultLocationTracker`/`MapModule` to change them.

- Foreground only. No updates, timers or uploads in the background.
- Two accuracy modes. The GPS (`High`) runs only within 200 m of an attraction that can be checked in at (open, not claimed, not
  dangerous) or while the scanner is open. It stays on until 250 m, so walking along the border does not switch every few
  seconds. Everywhere else the cheap `Balanced` mode runs. Android 12 and later with the system fused provider: one request with
  quality `BALANCED_POWER_ACCURACY` or `HIGH_ACCURACY`. Before that: the network provider (cell and Wi-Fi) in `Balanced`, the GPS
  provider in `High`. iOS: `desiredAccuracy` of ten metres in `Balanced`, best in `High`, and automatic pausing off.
- Few uploads: at most one per 5 s, none while the user has not moved 10 m (and one per minute when standing still).
- A weak fix is reported to the user only in `High`. The cheap mode gives rough fixes by design, so nothing is flagged and the dot
  is not dimmed there (check-in is off anyway, the user is far from any attraction).
- **The 10 m filter is not given to the platform.** A platform filter sends nothing to a user who stands still or walks slowly (10 m
  takes 7 s at walking speed), and the 5 s watchdog could not tell that from a lost signal: someone who stops at an attraction to
  scan a code would be "without GPS". The filter is applied to the uploads instead, which is where it saves network and
  battery. The platform is asked every 2 s with no distance filter. The GPS chip, not the wake-ups of the app, is the large cost.

**The 15 % figure is not verified.** It needs a real mid-range phone. Android: charge to 100 %, install the debug build,
`adb shell dumpsys batterystats --reset`, walk or replay a route for an hour with the map open, then `adb bugreport` and open
it in Battery Historian (look at the app's GPS, wake lock and CPU rows, and the battery level over the hour), or read the share of
the app in Settings > Battery. iOS: run the app from Xcode on a device, open the Energy Impact gauge in the Debug navigator, or
record the "Energy Log" template in Instruments, for an hour. Run once near an attraction (precise mode) and once away from them
(cheap mode), because the difference between the two modes is the point of the strategy. If the figure is over 15 %, raise
`sampleIntervalMs`, `preciseRadiusM` or `minIntervalMs` in `LocationSettings`.

Open points that only a device can answer: whether the network provider (older Android) and iOS in the cheap mode deliver a fix
at least every 5 s to a user who stands still (otherwise the watchdog shows "lost" there; the cure is a longer `lostAfterMs`),
and how GPS loss and recovery look in the real world (a tunnel, the forest park).

### Check-in (QR scan)

The camera button of the map and the "Check-in" shortcut open `ui/ScanScreen.kt`
(`scan?attractionId=...`; the preselected attraction is only a hint, the scanned code
decides which attraction is claimed). The logic is in `scan/` and has no UI:

- **Camera** (`scan/QrScannerView.kt`, expect/actual): Android uses CameraX (preview and
  frames) with the bundled ML Kit model `com.google.mlkit:barcode-scanning`, restricted to
  QR codes, so no Google Play services download is needed (the library still brings
  `play-services-tasks` and `play-services-base`, which are plain libraries). iOS uses an
  `AVCaptureSession` with an `AVCaptureMetadataOutput` for QR codes in a `UIKitView`; its
  preview layer follows the size and the orientation of the view. The Xcode project is
  not changed: `Info.plist` has `NSCameraUsageDescription`.
- **Permission** (`scan/CameraAccess.kt`): the screen asks the first time it opens. If the
  camera is refused, a modal explains it and its button opens the settings of the app
  (Android: app details, iOS: `UIApplicationOpenSettingsURLString`). It is checked again
  when the app resumes. If the camera cannot start for another reason, the screen says so.
- **Location gate** (`scan/LocationGate.kt`, `locationGate`, and `LocationTracker.checkInAllowed`): a code is sent
  only if the last fix of `LocationTracker` is at most 10 s old and accurate to 50 m or better (an unknown accuracy
  counts as weak) and the tracker says `checkInAllowed`, which is true only in the GPS state OK. While the state is WEAK or
  LOST the camera still opens and reads codes, but nothing is sent: the screen says the signal is weak, to wait or to move
  to open sky, and the same code is read again (and sent) as soon as the state is OK. The screen calls
  `setScannerOpen(true)` while it is open (precise GPS wherever the user is) and `setScannerOpen(false)` when it closes.
  The tracker asks the platform for a fix every 2 s, so the screen does not restart it.
- **State machine** (`scan/ScanController.kt`): idle, decoding, claiming, then success,
  "already yours" or error. Codes are ignored while one is running and after a success; the
  same code is ignored for 4 s; a different one is read at once. Codes that do not start
  with `TRV1.` are rejected on the phone, so the position is not sent to the backend for a
  code of another app.
- **Request** (`scan/CheckIn.kt`, `TouristApi.claim`): `POST /claims` with
  `{qrToken, lat, lon, accuracyM}`. 201 is a claim. 409 with the code `INVALID_CODE`,
  `CLOSED`, `DANGEROUS`, `WEAK_GPS` or `TOO_FAR`, 403 `PROFILE_INCOMPLETE` and 503
  `QR_NOT_CONFIGURED` each have a translated message (`scan/ScanMessages.kt`); an unknown
  answer gets a general message. `TOO_FAR` also says the distance when the attraction is in
  the cache (the id is read from the token). A network error has a "Try again" button that
  sends the same code with the newest fix. `ALREADY_CLAIMED` counts as done ("you have been
  here already"), because a retry of a lost answer gets it.
- **Live pin** (`CheckIn`): after a 201 or `ALREADY_CLAIMED` the attraction is marked claimed
  in the local database (`AttractionCache.markClaimed`), so the map redraws its marker green
  at once, and a catalogue sync starts. The catalogue version includes the claims of the user,
  so that sync is a 200 with the confirmed data. The new balance is in
  `MapModule.points` (`PointsBalance`) for the profile tab.

### Recommended route

The route button of the map (above the camera button) asks the backend for a route of up to 7
open, unclaimed attractions near the user. The logic is in `route/` and has no UI; the controls
are in `ui/RoutePanel.kt` and the map layers in `ui/RouteLayers.kt`.

- **Make a route** (`route/RouteController.kt`): the button opens a panel with the duration
  choice (30, 60 or 120 minutes, 60 at first) and at once calls `POST /routes?lang=` with
  `{lat, lon, durationMinutes}` and the latest fix. Without a fix nothing is sent and the
  panel says so. The refresh button and a new duration make a new route in the same way; the
  newest request wins. A 200 without stops (`NO_ATTRACTIONS_IN_REACH`) ends the route and
  shows a message. A network error, a 503 or another answer shows a message and keeps the
  route that was on screen.
- **Timing**: the 0.5 s of the draw start when the answer arrives. The route is drawn from
  the state as soon as the answer is in, with no further work. While the answer is awaited
  (the time of the network and the backend, which this app does not control) the panel shows
  a progress indicator.
- **Drawing** (`map/RouteGeoJson.kt`): a GeoJSON `LineString` (a `LineLayer`) from the position
  of the user through stop 1 to n in order, and one numbered badge per stop (a circle and a
  symbol layer with the digits; visited stops are green). It is a straight line, with no
  turn-by-turn navigation. The line is below the markers and the badges are above them. The
  digits use the font "Noto Sans Bold" of the map style.
- **Panel**: "x of n stops left" (a live region for screen readers), the approximate length
  (the sum of the straight legs between the stops, the backend sends no distance) and the
  estimated time (`totalMinutes`), and a list of the stops with the points they had when the
  route was made. The attraction card of a stop also shows those pinned points, not the
  current ones of the catalogue.
- **Dismiss**: clears the route from the screen and the database at once, with no question and
  no penalty, then calls `DELETE /routes/current`. If that call fails, it is repeated before
  the next read of the route, so that the route does not come back.
- **Claims**: `CheckIn` tells `RouteController.onClaimed` about every claim, on the route or not.
  The stop is marked claimed in the database and on the screen at once (the number of stops
  left drops), and `GET /routes/current` is read again. Claims off the route change nothing
  else. When the claim answer has `routeCompleted=true`, the route is cleared and a completion
  dialog shows `bonusPoints` (a live region, also on the scan screen). The balance in
  `PointsBalance` already includes the bonus.
- **Storage**: the active route is in the tables `route` and `route_stop` (see
  [Local database](#local-database)). At start it is restored from the database, so it is drawn
  at once, and the map then reads `GET /routes/current` each time it comes to the foreground:
  the answer replaces the local route (204 drops it). A route past its `expiresAt` (the end
  of the day in Europe/Bucharest) is dropped at start, by a timer while the app is open, and
  by every read. The route is also deleted on dismiss, on completion and at sign-out, and a
  route of another user is never restored.

### Danger alerts and push notifications

When the administrators flag an attraction as dangerous, the user hears about it in three ways.

- **Red area on the map.** The catalogue sync brings `dangerFlag` into the cache and the
  map draws the red circle. Without a route this is the 20 second catalogue sync. During a
  route an alert also starts a sync at once, so the red area is on the map within 30 seconds
  (at most 15 s until the next poll, then the sync).
- **Poll during a route (works without push).** `AlertPoller` calls
  `GET /routes/current/alerts?since=` every 15 seconds while a route is active and the app
  is in the foreground (the app cancels it in the background, and it starts again for a new
  route). `since` is the `serverTime` of the last good answer, kept in the database. 204
  stops the polling and the app reads its route again. For a new alert the app shows a
  red warning over every screen (an assertive live region, so TalkBack and VoiceOver read
  it) with the name, the message and, when `pointsAwarded > 0`, "You received N points". It
  then syncs the catalogue and reads the route again, so the stop shows as done or awarded.
  An alert is never shown twice (`AlertCenter`). A flagged attraction is already left out
  of the check-in shortcut and refused by the server, and its card shows the message.
- **Push (Android: on when the build has a `google-services.json`; iOS: not yet).** `PushRegistrar`
  (`expect fun createPushRegistrar()`) is a no-op by default and on iOS (there is no Apple push key yet).
  On Android `TravelerApplication` passes an `FcmPushRegistrar` to `MapPlatform(push = ...)` when Firebase is
  initialised, that is when the app was built with a `google-services.json` (see below). `PushTokens` calls
  `PUT /me/device-token` when the registrar gives a token (at start, when the token changes, and when the notification
  permission is granted; a failed call is repeated when the app comes to the foreground) and
  `DELETE /me/device-token?token=` at sign-out, before the session ends, and when the user takes the notification
  permission back. The backend keeps device tokens only for tourists who allow notifications, so **no token is
  registered while the permission is missing** (Android 13 and newer).
  `PushMessageHandler` treats `{type: danger, attractionId}` like a polled alert, and
  `PushDispatcher.dispatch(data)` is where the messaging service hands over the message.
- **Notification permission.** On Android 13 and newer the app asks for `POST_NOTIFICATIONS` when the tourist starts a
  route (the route button), not at the first launch: a short explanation first (`PushPermissionPrompt`,
  "Allow" / "Not now"), then the system dialog. "Not now" or a refusal changes nothing else: the map, the poll and
  the red warning inside the app keep working. The permission state is read again when the app resumes.

### Firebase Cloud Messaging (Android)

Code: `androidApp/.../push/` (`FcmPushRegistrar`, `TravelerMessagingService`, `SafetyAlerts`) and
`shared/.../push/` (`PushTokens`, `PushPermission`, `PushPermissionPrompt`, `needsOwnNotification`).

- **How the build works with and without the Firebase file.** `androidApp/google-services.json` is not in the
  repository (it is in `.gitignore`). `androidApp/build.gradle.kts` applies the `com.google.gms.google-services` plugin
  only when the file exists. Without it (CI, other developers) the build is the same as before, Firebase is not
  initialised, and `TravelerApplication` keeps `NoPushRegistrar`; the Firebase library and the (idle) service are in the
  app either way, so the dependency lock files do not depend on the file. With the file, Firebase initialises at start
  and the app registers its token.
- **What is needed from Firebase.** A Firebase project with an Android app whose package name is `ro.upb.traveler`;
  download its `google-services.json` into `androidApp/`; the backend needs the service account key of the same
  project (`TRAVELER_PUSH_PROVIDER=fcm` and `TRAVELER_PUSH_FCM_SERVICE_ACCOUNT_JSON`, see the tourist-backend README).
  A release build must be made with the file in place. Nothing from the file is committed.
- **Messages.** The backend sends a message with a `notification` (title "Atenție: <name>" / "Warning: <name>", body =
  the warning), `data` `{type: danger, attractionId}` and `android.notification.channel_id = safety_alerts`.
  In the background the system shows the notification in the "Safety alerts" / "Alerte de siguranță" channel (high
  importance, created when the app starts and named by the manifest as the Firebase default channel) and a tap opens the
  app on the map. In the foreground `TravelerMessagingService.onMessageReceived` passes the data to `PushDispatcher`
  and the app shows its red warning. A data-only danger message in the background gets a notification made by the
  app itself (`needsOwnNotification`, `SafetyAlerts.show`).
- **Not done here.** Delivery is not tried against Firebase from this repository (no project yet): it needs a phone with
  Google Play services and the real `google-services.json`.

iOS APNs: enable the Push Notifications capability and an APNs key in the Apple developer
account, call `UIApplication.registerForRemoteNotifications()` from the app delegate, pass
the device token (hex) to the registrar and the notification `userInfo` to
`PushDispatcher.dispatch`. The `actual` in `PushRegistrar.ios.kt` has a TODO for this.

### Feature flags

The backend can switch a feature off when a module or an external service fails (US-14, `GET /features`). The app
disables the entry points of that feature and keeps everything else working. The code is in `shared/.../features/`
(`FeatureFlags`) and `ui/FeatureGate.kt`.

- **Keys:** `checkin`, `routes`, `marketplace`, `vouchers`, `profile`, `alerts`. `GET /features` answers
  `{flags: [{key, enabled, reason}], updatedAt}`; `reason` is null, `unavailable` or `maintenance`. Keys that the app does not
  know are ignored.
- **Polling:** `FeatureFlags.run()` reads the flags at once and then every 60 seconds, only while the app is in the foreground
  (it runs under `repeatOnLifecycle(STARTED)` in `App.kt`). While a feature is off it reads every 15 seconds, so that a feature comes back
  within a minute of the recovery. It also reads at once after a 503 `FEATURE_UNAVAILABLE` and after three failed calls in a row
  (network error or 5xx). If a read fails, the last answer stays.
- **Local state:** a gated call that answers 503 with code `FEATURE_UNAVAILABLE` switches that feature off on this phone at
  once, without waiting for the next read. `ApiClient` turns the answer into `FeatureUnavailableException` (with the
  `feature` and the `Retry-After`) and reports it to `FeatureFlags`; it never signs the user out. The feature comes back when
  `/features` says enabled (at the earliest 10 s after the 503), or when the `Retry-After` (5 to 120 s, 30 s without the
  header) has passed: then the entry points are enabled for one try, and the next good answer ends the state. A new 503 starts it
  again. The flag of the backend always wins over the local state.
- **What is gated:** actions only. The map, the markers, the attraction cards and a route that is already on screen come from the
  phone and stay. Check-in: the camera button, the check-in shortcut and the check-in button of the card become disabled controls with
  "Temporar indisponibil" / "Temporarily unavailable", the scan screen is replaced by the same message, and a banner explains it. Routes: the
  route button is disabled with the explanation; a route on screen keeps its stops, with the duration choice and the refresh disabled
  (ending the route still works). Alerts: the poll pauses and no warning is shown, without a message; both return with the feature.
  The marketplace and voucher tabs are wrapped in `FeatureGate`. The banners are live regions.
- **Offline admin backend:** nothing changes for the data. The tourist backend serves its last known copy of the attractions
  and rewards, and the app has its local cache, so the map, the attractions and the route keep working.

How the marketplace, voucher and profile screens (on their own branches) wrap their actions after the merge:

```kotlin
// A whole screen that needs the backend of the feature: the placeholder replaces it while the feature is off.
composable(TopLevelDestination.Marketplace.route) { FeatureGate(FeatureKey.Marketplace) { MarketplaceScreen() } }

// A screen that must stay visible (the reward list comes from the cache) and only its actions are gated:
val redeem = rememberFeatureAccess(FeatureKey.Marketplace)
Button(onClick = onRedeem, enabled = redeem.isEnabled) { Text(...) }
if (!redeem.isEnabled) Text(stringResource(Res.string.feature_unavailable_title))   // short explanation next to it
```

- Marketplace: `FeatureKey.Marketplace` around "redeem" (the reward list and the points stay readable from the cache). Vouchers:
  `FeatureKey.Vouchers` around the voucher actions. Profile: `FeatureKey.Profile` around "save" and the phone change only; never
  around the sign-out button, which must always work. `FeatureBanner(listOf(FeatureKey.Profile))` is already shown on the profile tab.
- Calls of those screens must go through `ApiClient`, so that a 503 `FEATURE_UNAVAILABLE` is reported by itself; catch
  `FeatureUnavailableException` where the call is made and show the same "temporarily unavailable" text, not an error. To let a good
  answer end the local state, `FeatureKey.forPath` maps the paths of the backend (`/claims`, `/routes`, `/routes/current/alerts`, `/rewards` and `POST /vouchers` to `Marketplace`, `/me/vouchers` to `Vouchers`, `/me/profile` and `/me/phone/...` to `Profile`); a new gated path is added there, and the longer path goes first.
- A new gated screen or button adds its text in both languages to `composeResources` and, for a banner, a case in `FeatureKey.bannerRes()`.

### Photos

`GET /attractions/{id}/photo` needs the Bearer token, so the photo is loaded by
`data/PhotoStore.kt` through `ApiClient` (which also refreshes the token) and kept as
bytes in the `photo` table, by its `photoUrl` (the url has the version of the photo,
`?v=`). Photos of removed attractions are deleted with them, and the missing ones are
downloaded in the background after each catalogue change. Coil 3 with the Ktor
fetcher was not used: it adds libraries to lock and scan, and it would still need a
custom fetcher to share the token refresh of `ApiClient`. The decoder is
`decodeToImageBitmap` of Compose Multiplatform (WebP works on both platforms).

### First start and offline tiles

When the cache has no catalogue of the signed-in user, the map screen first shows a
progress bar (`data/FirstRun.kt`). The catalogue and the tiles of central Sinaia load
at the same time. The catalogue is required (on failure there is a retry button). The
tiles are best effort: the app goes on when they are done, or when the 15 seconds of
the first launch are used up (the download goes on in the background).

The tiles use the offline pack API of MapLibre Compose 0.20
(`map/SinaiaTilePrefetcher.kt`): one pack of the style, the sprites, the fonts and the
vector tiles for zoom 10 to 15 between 25.525 E, 45.335 N and 25.570 E, 45.370 N
(a few megabytes). The pack is created once and found again at the next start. Tiles
outside the pack are cached by the ambient cache of MapLibre while the user pans. The
pack and the ambient cache are managed by MapLibre, not by the SQLDelight database.

## Look: theme, fonts, icons

The app uses the Traveler look shared with the admin web app and the authentik
sign-in pages (palette and logo sources in [`../branding/`](../branding)).

- `shared/.../ui/theme/TravelerTheme.kt` holds the palette (`TravelerColors`), the
  Material 3 colour scheme, the shapes (2 dp fields, 16 dp cards) and the
  typography. `App` wraps the whole UI in `TravelerTheme`. Use
  `MaterialTheme.colorScheme` in screens, not new hex values.
- The app is light only: it never followed the dark mode of the phone, and the
  Alacrity design has no dark palette. `TravelerThemeTest` checks that every
  text/background pair of the scheme meets WCAG AA (4.5:1) and that field
  outlines have 3:1.
- Lexend (text) and Lexend Deca (headings, titles) are bundled as compose
  resources in `shared/src/commonMain/composeResources/font/` (static instances,
  Latin and Latin Extended, SIL Open Font License 1.1, see `branding/README.md`).
- Map colours keep their meaning: unclaimed places violet rings, claimed green,
  closed grey, danger areas and their markers the error red (`MapColors`), the
  route line the accent violet.
- Android launcher icon: adaptive icon with the violet `#3F3170` background, the
  white mark as foreground (inside the safe zone) and as monochrome layer for
  themed icons (`androidApp/src/main/res/drawable-v24/ic_launcher_foreground.xml`).
- iOS icon: `iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/app-icon-1024.png`,
  rendered from `branding/traveler-app-icon.svg` with
  `rsvg-convert -w 1024 -h 1024` (no transparency), and the accent colour of the
  iOS project is the brand violet.
- Buttons keep the Material 3 pill shape: a near-square button needs a shape on
  each button, which is not done yet.

## Sign-in

Tourists sign in with the "Traveler app" provider of authentik: a public client
(`traveler-app`), authorization code with PKCE (S256), scopes
`openid profile email offline_access`. Access tokens last 15 minutes and refresh
tokens 30 days. Sign-in is with authentik accounts for now. Google sign-in comes
later through authentik and needs no change in the app.

The code is in `shared/src/commonMain/kotlin/ro/upb/traveler/auth` (flow) and
`.../api` (backend calls).

Flow:

1. The login button first checks the network and that the discovery document of
   the provider answers within 1.5 s (`ConnectivityGate`). If not, the app shows
   "no internet" or "sign-in service unavailable" within 2 s and does not open
   the provider page.
2. The system browser opens the provider page (Android: Custom Tabs, iOS:
   `ASWebAuthenticationSession`). The redirect `ro.upb.traveler:/oauth2redirect`
   brings the code back. The `state` is checked, then the code is exchanged.
3. `POST /auth/session` starts the session on the backend. The answer decides the
   screen: `profileComplete=true` opens the map, `false` the profile form (route
   `complete-profile`, see "Profile" below), and 403 (deactivated account) the
   login screen with a message.
4. At the next start, a refresh token that is under 30 days old is used to go
   straight to the app (refresh if the access token has expired, then
   `POST /auth/session`). The 30 days count from the login, or from the last
   refresh that returned a new refresh token. If the provider refuses the token,
   the login screen opens.
5. Sign out (Profile tab) revokes the refresh token, calls `POST /auth/logout`
   (both best effort, 1.5 s at most), deletes the tokens and shows the login
   screen.

`ApiClient` adds `Authorization: Bearer` to every backend call. On 401 it
refreshes the token once and repeats the call. If that fails, the login screen
opens. New features call `apiClient.request("/path")`. The backend answers 403
("No session for this account") to every call except `/auth/session` until the
session is started, which happens at each login and cold start.

A deactivated or deleted account ends the session at once, not at the next
launch: the backend answers every call with 403 and the problem `code`
`ACCOUNT_DEACTIVATED` (or `ACCOUNT_UNKNOWN` when the account is gone). On exactly
these codes `ApiClient` deletes the stored session, throws
`AccountDeactivatedException` (a `SessionExpiredException`) and emits
`accountDeactivated`; the app shows the login screen with "Your account is
deactivated". Any other 403 does nothing to the session, and `/auth/session`
keeps answering the deactivated account as a response (the login flow needs it
for the cancel-deletion option).

Errors on the login screen are in Romanian (default) and English: cancelled,
no internet, provider unavailable, account deactivated, session expired and
unknown.

## Profile

A new account (`profileComplete=false`) lands on the profile form, in
`shared/src/commonMain/kotlin/ro/upb/traveler/profile` (logic) and `.../ui/ProfileScreens.kt`
(screens). Texts are in Romanian and English; the language sent with the profile
is the one of the app (`ro` or `en`).

1. Form: first name, last name, phone and the checkbox "I am at least 16".
   Names are trimmed and have 1 to 80 characters. The phone follows the backend
   rules: E.164 (`+40721234567`), `00` instead of `+`, or a Romanian mobile
   number `07xx xxx xxx` (spaces, dashes, dots and brackets are ignored). The
   app sends the E.164 form. Errors show under the fields after the first try.
   Without the checkbox nothing is sent and a warning says the app is for users
   aged 16 and over (the server's `AGE_NOT_CONFIRMED` shows the same warning).
2. "Send code" calls `POST /me/phone/send-code` and opens the code step. "Send a
   new code" is enabled after a 60 s countdown. On 429 the `Retry-After` seconds
   are counted down on screen (60 s if the header is missing or not a number).
3. "Confirm and save" calls `PUT /me/profile`. `CODE_INVALID`, `CODE_EXPIRED` and
   `TOO_MANY_ATTEMPTS` have their own messages (the last two offer a new code at
   once). `PHONE_ALREADY_USED` and `AGE_NOT_CONFIRMED` send the user back to the
   form. The typed values are never cleared by an error.
4. On success `AuthManager` calls `POST /auth/session` again. The state then says
   `profileComplete=true` and the app starts its navigation again from the map,
   so the form is not in the back stack. If that call fails, the state is
   updated locally (the profile is saved on the backend).

`ProfileSetupModel` holds the form and `ProfileTabModel` the Profile tab. Both
live in `AuthManager`, which lives in the application, so they survive rotation.
Sign-out clears them. The Profile tab shows name, phone and points from
`GET /me/profile` (404 shows "profile not completed") and the Sign out button.

### Why not AppAuth

The spec names AppAuth. The OIDC steps are in common Kotlin instead (Ktor, about
300 lines, all covered by tests with a mock server), and only the browser part
is native. Reasons: AppAuth-Android and AppAuth-iOS have different APIs, so each
would need its own wrapper and the token logic would exist twice; AppAuth-iOS
comes as a CocoaPods or Swift package, which means editing the Xcode project by
hand, and the iOS build only runs in CI. The native parts are small:
`CustomTabsBrowserSession` (androidx.browser) and
`WebAuthenticationBrowserSession` (AuthenticationServices from Kotlin/Native).
The ID token is not used: the backend validates the access token.

### Token storage

- Android: the tokens are JSON, encrypted with AES-256-GCM. The key lives in the
  Android Keystore (alias `traveler_token_key`) and never leaves it. The file is
  `auth_tokens.bin` in the app's no-backup folder. `EncryptedSharedPreferences`
  is deprecated and not used. A file that cannot be decrypted counts as empty.
- iOS: one generic password item in the Keychain, readable after the first
  unlock and only on this device (`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`).

Nothing else stores or logs tokens.

### Settings

Set at build time, like the map style: a Gradle property (`-P...` or
`~/.gradle/gradle.properties`) or an environment variable.

| Setting | Gradle property | Environment variable | Default |
| ------- | --------------- | -------------------- | ------- |
| Issuer | `traveler.oidcIssuer` | `TRAVELER_OIDC_ISSUER` | `https://traveller-auth.lucasain.dev/application/o/traveler-app/` |
| API base URL | `traveler.apiBaseUrl` | `TRAVELER_API_BASE_URL` | `https://traveller.lucasain.dev` |
| Redirect URI | `traveler.oidcRedirectUri` | `TRAVELER_OIDC_REDIRECT_URI` | `ro.upb.traveler:/oauth2redirect` |

The discovery document is read from `<issuer>/.well-known/openid-configuration`.
Its issuer must equal the setting and its endpoints must use https. The scheme of
the redirect URI is also put in the Android manifest.

Server side: the provider "Traveler app" in authentik reads its redirect URI from
`TRAVELER_APP_REDIRECT_URI`. It must be `ro.upb.traveler:/oauth2redirect`, the
same value as the app. If you change one, change the other.

## Marketplace and vouchers

The Marketplace tab (`ui/MarketplaceScreen.kt`) shows the point balance and the
rewards of `GET /rewards`, cheapest first, with pull to refresh and loading,
empty and error states. A reward the user cannot afford has a disabled redeem
button and says how many points are missing. The balance and the missing
points are computed from the same balance, so they stay right after a
redemption. Redeeming opens a confirmation with the cost, the balance after
and, for a reward with several stores, a store picker (the confirm button
stays disabled until a store is chosen). The Vouchers tab lists
`GET /me/vouchers`: valid vouchers open the QR screen, used and expired ones
are greyed out with their dates.

The logic is in `market/` and does not depend on the UI. `MarketModule` holds
the three states (reward list, voucher list, redeem flow). One instance lives
for the whole process and per user (`MarketModule.forUser`), so a redemption
that is running survives the rotation of the screen.

Redeeming sends `POST /vouchers` with an `Idempotency-Key` (a random UUID per
attempt). If the result is unknown (no answer, 5xx, 429) the key is kept: the
"Try again" button, and a new confirmation of the same reward and store, send
the same key, and the backend returns the same voucher and takes the points
once. A final answer (201, 409, 400, 403) ends the attempt, and the next one
gets a new key. After a refusal the list is loaded again (a balance that
changed elsewhere is shown at once). After an unknown result that the user
closes, the balance and the voucher list are loaded again too.

The key lives in memory only. If the app is killed while a request has no
answer, the next attempt has a new key: the voucher list then shows whether
the first one went through.

### Offline wallet and last data

The vouchers and the rewards list are kept on the phone (`data/MarketStore.kt`, the tables of
`Market.sq`, the same SQLDelight database as the attraction cache), so a voucher QR can be shown in
a store without signal and the marketplace keeps showing the last rewards.

- **What is saved.** After every good `GET /me/vouchers` the whole list is replaced (code, QR token,
  reward name, store with address, points spent, status, issue, validity and use dates). After every
  redemption the new voucher is added at once, next to the saved ones. After every good `GET /rewards`
  the balance and the rewards with their stores are replaced. Nothing else is stored: no profile, no
  claims, no idempotency keys. The `qrToken` is stored as the backend sent it, in the private
  database of the app (not encrypted separately, like the rest of the cache).
- **When it is shown.** When a load fails (no connection, 5xx, 503 `FEATURE_UNAVAILABLE`) and the
  screen has no newer data, `MarketModule` shows the saved copy (`Ready.savedAtMillis` is set). With
  nothing saved the error and "Try again" stay, as before. A copy saved by another user is never
  shown. A list that came from the backend and fails to refresh stays on screen with the old banner.
- **Notes.** Saved vouchers have a note with the time of the last update and a warning that the status
  may be out of date, on the list and on the QR screen. The phone never changes a status by itself,
  except that a voucher whose `expiresAt` has passed is shown as expired and its QR is hidden, as with
  live data. The saved rewards show the balance with the same kind of note.
- **Redeeming.** Redeeming needs the backend: while the rewards come from the phone, every redeem
  button is disabled and says so, and `startRedeem` does nothing.
- **Feature switched off.** If `GET /features` turns the vouchers or the marketplace off, the tabs
  still show the saved data (nothing is requested) instead of the "unavailable" placeholder; with
  nothing saved they show the placeholder. The QR screen is not behind the flag: it draws the code
  from data the phone already has.
- **Sign-out.** The saved vouchers and rewards (and the copy on screen) are deleted at sign-out, when
  the session ends and after the deletion of the account, in the same place as the attraction cache
  and the route (`MarketModule.clear()`, called from `App.kt`).

### QR code

`qr/QrCode.kt` encodes the `qrToken` with
[`io.github.alexzhirkevich:qrose-encoder-matrix`](https://github.com/alexzhirkevich/qrose)
(MIT, Kotlin Multiplatform with Android and iOS builds, maintained, on the same
Compose line as the app). Only the encoder is used: it returns the module
matrix, so the app draws the code itself (`ui/QrCodeView.kt`) and the tests can
read it. Settings, chosen for a code that a phone camera reads on a screen:

- error correction level M (about 15 % of the code can be unreadable), version
  chosen by the length of the token (about 8, 49 modules);
- the mask with the lowest penalty of ISO 18004 (the library always uses mask 0);
- black modules on a white square, a quiet zone of 4 modules, a whole number of
  pixels per module, in light and dark theme alike.

`androidHostTest` decodes the matrix with ZXing (a test dependency only) to
prove that a reader gets the token back, also at small sizes and with a damaged
patch. The voucher screen keeps the screen on while the code is shown
(`KeepScreenOn`: `keepScreenOn` on Android, `idleTimerDisabled` on iOS).

## Local database

SQLDelight creates `TravelerDatabase` (package `ro.upb.traveler.db`) from
`shared/src/commonMain/sqldelight`. The table `attraction` holds the catalogue of
`GET /attractions`: position, points, status, danger, `claimed`, the photo path
(`photo_key`) and the texts, in the `_ro` or the `_en` columns, according to the
language of the last sync. `catalogue_state` holds the version, the language and the
user of the cache. `photo` holds the photos. `AttractionCache` replaces the catalogue
in one transaction (`replaceAll`, HTTP 200). The drivers are
`AndroidDatabaseDriverFactory` (SQLite) and `IosDatabaseDriverFactory`.

`route` (one row) and `route_stop` hold the active recommended route: its id, user,
duration, estimated minutes and expiry, and for each stop the order, the pinned points, the
position, the name and the claimed state (`RouteStore`).

`alert_cursor` (one row) holds the `since` of the danger alert poll (`AlertCursorStore`).

`saved_voucher` with `wallet_state` (user and time of the save) and `saved_reward` with `rewards_state`
(user, balance, time) hold the offline wallet (`MarketStore`, see [Offline wallet](#offline-wallet-and-last-data)).

The schema has version 5. `1.sqm` migrates the skeleton database (version 1): it adds
`claimed`, the language and the user of the cache, and the `photo` table, and keeps
the rows. `2.sqm` adds the two route tables, `3.sqm` the alert cursor, `4.sqm` the wallet tables. When the schema changes, change the `.sq` files and add the next `.sqm`
file; `MigrationTest` shows how to test it.

## Dependency locking

Gradle writes the resolved version of every dependency to `gradle.lockfile` in
each module, and the build uses these files. The dependency scan workflow
reads them (OSV-Scanner). After you change a version, refresh them and commit
the result:

```sh
./gradlew resolveAndLockAll --write-locks
```

## CI

`.github/workflows/mobile.yml` runs on changes in `mobile/`:

- Android (Linux): `assembleDebug`, `allTests` and `lint`.
- iOS (macOS): links the shared framework for the simulator and builds
  `iosApp` with `xcodebuild`, without code signing. **Paused on pull requests and pushes**
  because the macOS runner is slow and there is no iOS release yet; start it by hand from the
  Actions tab (workflow "Mobile", "Run workflow") after changing iOS code. The Android job still
  runs on every change.
