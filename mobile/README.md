# mobile

Traveler mobile app for tourists.

Its backend is [`tourist-backend/`](../tourist-backend). Tourists sign in
through the Traveler app OIDC application in authentik.

This is the skeleton of the app: the bottom bar, the map of Sinaia, and the
local database. The other screens are empty placeholders.

## Stack

Kotlin Multiplatform with Compose Multiplatform (one UI for Android and iOS),
Navigation Compose, [MapLibre Compose](https://github.com/maplibre/maplibre-compose)
for the map and SQLDelight for the local cache. The versions are in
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
| `shared/src/commonMain` | Code for both platforms: `App.kt`, `navigation/`, `ui/`, `map/`, `data/`, the SQLDelight schema in `sqldelight/` and the texts in `composeResources/` |
| `shared/src/androidMain`, `iosMain` | Platform code: database drivers and the iOS entry point |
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

## Local database

SQLDelight creates `TravelerDatabase` (package `ro.upb.traveler.db`) from
`shared/src/commonMain/sqldelight`. The first table, `attraction`, holds the
catalogue of `GET /internal/v1/attractions` (InternalAttraction): position,
points, danger flag, QR version, photo key, version and the Romanian and English
texts. `catalogue_state` holds the highest version stored, which is sent as
`since` on the next sync. `AttractionCache` applies one answer in a single
transaction (removed attractions are deleted). The drivers are
`AndroidDatabaseDriverFactory` (SQLite) and `IosDatabaseDriverFactory`.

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
