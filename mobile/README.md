# mobile

Traveler mobile app for tourists.

Its backend is [`tourist-backend/`](../tourist-backend). Tourists sign in
through the Traveler app OIDC application in authentik.

The app has the sign-in, the bottom bar, the map of Sinaia with the attractions
(see [Map](#map)), the QR check-in (see [Check-in](#check-in-qr-scan)), the recommended
route (see [Recommended route](#recommended-route)), the danger alerts, the feature flags that disable a failing feature (see
[Feature flags](#feature-flags)) and the local database. The other screens are empty placeholders.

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
| `shared/src/commonMain` | Code for both platforms: `App.kt`, `navigation/`, `ui/`, `map/`, `location/`, `scan/`, `route/`, `alerts/`, `features/`, `auth/`, `api/`, `data/`, the SQLDelight schema in `sqldelight/` and the texts in `composeResources/` |
| `shared/src/androidMain`, `iosMain` | Platform code: database drivers, token storage, browser sessions, network checks, location trackers, the QR scanner views and the iOS entry point |
| `shared/src/commonTest`, `androidHostTest` | Unit tests (the database tests use an in-memory SQLite) |
| `androidApp/` | Android application: manifest, icons and `MainActivity` |
| `iosApp/` | Xcode project with the SwiftUI shell that hosts the shared Compose UI |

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
  It runs when the map opens and then every 60 seconds while the app is in the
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
  works offline. It does not use a fix that is less accurate than 50 m, because a
  coarse position can be far from the real one. The scan is described in [Check-in](#check-in-qr-scan).

### Location

`location/LocationTracker.kt` gives the position while the map is on screen
(foreground only): a fix at most every 5 s and only after 10 m of movement. Android
uses `LocationManager`: the app does not depend on Google Play services, which
`FusedLocationProviderClient` needs, and nothing new has to be locked and
scanned. iOS uses `CLLocationManager` ("when in use"; it has no minimum interval, the
distance filter gives about one fix per second while walking). The map explains why
it needs the location before the system dialog opens; if the user refuses, a card
points to the settings of the app. The GPS states (OK, weak, lost), their banners and
the upload of positions are part of US-03: they read `LocationTracker.location`,
which has the accuracy and the time of each fix.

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
- **Location gate** (`scan/LocationGate.kt`, `locationGate`): the check-in uses the last fix
  of `LocationTracker`, only if it is at most 10 s old and accurate to 50 m or better (an
  unknown accuracy counts as weak). Otherwise nothing is sent: the screen shows "waiting for
  a precise location" and the same code is read again when the fix is good. When US-03 has
  its own GPS states, switch this function to them. While there is no good fix the screen
  restarts the tracker every 3 s, because the tracker only reports a fix after 10 m of
  movement and a user who stands still would get none.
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
  map draws the red circle. Without a route this is the 60 second catalogue sync. During a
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
- **Push (not switched on yet).** `PushRegistrar` (`expect fun createPushRegistrar()`) is
  a no-op on Android and iOS: the backend writes pushes to a log on the test environment, and
  there is no Firebase project or Apple push key yet. `PushTokens` is ready: it calls
  `PUT /me/device-token` when a registrar gives a token (at start and when the token
  changes; a failed call is repeated when the app comes to the foreground) and
  `DELETE /me/device-token?token=` at sign-out, before the session ends.
  `PushMessageHandler` treats `{type: danger, attractionId}` like a polled alert, and
  `PushDispatcher.dispatch(data)` is where a provider's service hands over the message.

To switch Firebase Cloud Messaging on (Android):

1. Add a Firebase project and put its `google-services.json` in `androidApp/` (it is not
   in the repository), add the `com.google.gms.google-services` plugin to `androidApp` and
   `firebase-messaging` to the dependencies, then re-lock (see "Dependency locking")
   and run the OSV check.
2. Implement `FcmPushRegistrar(context)` in `androidMain` (`FirebaseMessaging.getInstance().token`
   for `currentToken()`, and `onNewToken` of a `FirebaseMessagingService` for `start`) and pass it
   as `MapPlatform(push = ...)` in `TravelerApplication`. The `actual` in
   `PushRegistrar.android.kt` has a TODO for this.
3. In the `FirebaseMessagingService`, call `PushDispatcher.dispatch(message.data)`. The
   backend sends a data message with `type` and `attractionId`; show the notification
   (title "Atenție: <name>" / "Warning: <name>", body = the message) when the app is in the
   background, and on Android 13 and newer ask for `POST_NOTIFICATIONS`.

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
  answer end the local state, add the paths to `FeatureKey.forPath` (for example `/rewards/...` to `Marketplace`).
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
   screen: `profileComplete=true` opens the map, `false` the placeholder "Complete
   your profile" (route `complete-profile`, built in US-02.4), and 403
   (deactivated account) the login screen with a message.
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

Errors on the login screen are in Romanian (default) and English: cancelled,
no internet, provider unavailable, account deactivated, session expired and
unknown.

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

The schema has version 4. `1.sqm` migrates the skeleton database (version 1): it adds
`claimed`, the language and the user of the cache, and the `photo` table, and keeps
the rows. `2.sqm` adds the two route tables, `3.sqm` the alert cursor. When the schema changes, change the `.sq` files and add the next `.sqm`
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
  `iosApp` with `xcodebuild`, without code signing.
