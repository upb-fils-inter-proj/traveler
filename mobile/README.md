# mobile

Traveler mobile app for tourists.

Its backend is [`tourist-backend/`](../tourist-backend). Tourists sign in
through the Traveler app OIDC application in authentik.

This is the skeleton of the app: sign-in, the bottom bar, the map of Sinaia and
the profile form, the Profile tab and the local database. The other screens are
empty placeholders.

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
| `shared/src/commonMain` | Code for both platforms: `App.kt`, `navigation/`, `ui/`, `map/`, `auth/`, `api/`, `data/`, the SQLDelight schema in `sqldelight/` and the texts in `composeResources/` |
| `shared/src/androidMain`, `iosMain` | Platform code: database drivers, token storage, browser sessions, network checks and the iOS entry point |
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
