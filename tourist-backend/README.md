# tourist-backend

Backend of the [`mobile/`](../mobile) app (Spring Boot 3 / Java 21).

It has its own PostgreSQL 16 + PostGIS database and talks to
[`admin-backend/`](../admin-backend) only over the private network.

## Build and test

Java 21 and Maven are required.

```bash
mvn verify -DskipITs     # build, unit tests, contract tests, format check
mvn verify               # also runs the integration tests (*IT), which need Docker
mvn spotless:apply       # fix formatting
```

The integration tests start PostgreSQL 16 with PostGIS in Docker and run every
Flyway migration in `src/main/resources/db/migration`.

## Configuration

The database comes from the environment: `SPRING_DATASOURCE_URL`,
`SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD`. The application
runs the migrations when it starts.

`TRAVELER_ADMIN_BACKEND_BASE_URL` is the address of the admin backend (default `http://admin-backend:8080`).

| Variable | Meaning |
| --- | --- |
| `TRAVELER_SECURITY_ISSUER` | Exact issuer of the access tokens, `<authentik>/application/o/traveler-app/` |
| `TRAVELER_SECURITY_JWK_SET_URI` | JWKS of the same provider, `.../application/o/traveler-app/jwks/` |
| `TRAVELER_SECURITY_AUDIENCE` | Required `aud`, default `traveler-app` (the client ID of the "Traveler app" provider) |
| `SPRING_DATA_REDIS_HOST`, `_PORT`, `_PASSWORD` | Redis of the account status and attraction caches, the one-time codes and the rate limits (default `localhost:6379`, no password) |
| `TRAVELER_QR_PUBLIC_KEY` | Ed25519 public key that checks the QR tokens, base64 of the X.509 SubjectPublicKeyInfo DER (44 bytes). Without it `POST /claims` answers 503 |
| `TRAVELER_VOUCHER_SIGNING_KEY` | Ed25519 private key that signs the QR tokens of vouchers, base64 of the PKCS#8 DER. Without it `POST /vouchers` answers 503 |
| `TRAVELER_INTERNAL_AUTH_ISSUER`, `_JWK_SET_URI`, `_AUDIENCE` | Service token check on `/internal/**`: issuer and JWKS of `traveler-admin-backend`, audience default `traveler-admin-backend` |
| `TRAVELER_INTERNAL_AUTH_PERMIT_ALL` | `true` switches that check off, for local development only (default `false`) |
| `TRAVELER_SERVICE_CLIENT_TOKEN_URI`, `_CLIENT_ID`, `_CLIENT_SECRET` | This backend as a client of the admin backend: token endpoint of authentik, `traveler-tourist-backend` and its secret. Without a secret calls carry no token |
| `TRAVELER_S3_ENDPOINT` | Address of the S3-compatible object storage with the attraction photos, e.g. `http://object-storage:9000` |
| `TRAVELER_S3_REGION` | Region for request signing, default `us-east-1` |
| `TRAVELER_S3_BUCKET`, `TRAVELER_S3_ACCESS_KEY`, `TRAVELER_S3_SECRET_KEY` | Bucket and key of the storage (same names as in the admin backend). The key can read and write: the photos are read, the data exports are written under `exports/` |
| `TRAVELER_ACCOUNT_DELETION_GRACE_PERIOD` | Days between `DELETE /me` and the erasure of the account, default `7d`; the backend refuses to start with 30 days or more |
| `TRAVELER_ACCOUNT_IDENTITY_DELETION_WARN_AFTER` | Age of a pending deletion of the authentik identity of an erased tourist after which every run logs a warning, default `3d` |
| `TRAVELER_ACCOUNT_IDENTITY_DELETION_READ_TIMEOUT` | Read timeout of that call to the admin backend, default `15s` |
| `TRAVELER_ACCOUNT_EXPORT_RETENTION` | How long a finished data export can be downloaded, default `7d` |
| `TRAVELER_ADMIN_BACKEND_CONNECT_TIMEOUT`, `_READ_TIMEOUT` | Timeouts of the calls to the admin backend, default `500ms` and `1s` |
| `TRAVELER_HEALTH_INTERVAL` | How often the health monitor runs, default `5s` |
| `TRAVELER_FEATURES_CACHE_TTL` | How long the feature flags are kept in memory, default `3s` |
| `TRAVELER_SMS_PROVIDER` | How phone verification codes are sent. Required, no default. `log` (test environment) or `twilio` |
| `TRAVELER_TWILIO_ACCOUNT_SID`, `TRAVELER_TWILIO_API_KEY_SID`, `TRAVELER_TWILIO_API_KEY_SECRET`, `TRAVELER_TWILIO_VERIFY_SERVICE_SID` | Twilio Verify settings (`AC...`, `SK...`, secret, `VA...`), required with `twilio`; see SMS provider |

Without an issuer and a JWKS URL every token is rejected (401). In the test
environment the compose file sets them; the backend reads the keys from
`authentik-server` over the `authentik-edge` network.

## Authentication

Same approach as the admin backend: a Spring Security OAuth2 resource server
checks signature, expiry, exact issuer and audience. Tokens of the
`traveler-admin` provider have another audience and are rejected. Errors are
`application/problem+json`. Everything is authenticated except
`/actuator/health/**`, `/v3/api-docs/**`, `/swagger-ui/**` and `/swagger-ui.html`.

Code: package `ro.upb.traveler.tourist.auth`.

### Service tokens (`/internal/**`)

`/internal/**` is only reachable on the private network (the gateway answers 404
for it) and also needs a service token: authentik's `traveler-admin-backend`
client, exact issuer, JWKS and audience from `traveler.internal-auth.*`. It has
its own filter chain (ordered first) and its own decoder, so a user token gets
401 there and a service token gets 401 on the user API. `permit-all` is only for
local development. In tests, `ServiceTokens` signs the tokens of the admin
backend.

For its own calls to the admin backend, `ServiceTokenProvider` (package
`serviceauth`) gets a client-credentials token with `traveler.service-client.*`
(0.5 second timeouts), keeps it until 30 seconds before it expires, and a
`ServiceTokenInterceptor` on the generated client adds it. After a 401 it gets a
new token and sends the request once more. Setup of authentik: `infra/test/DEPLOY.md`,
"Service clients".

### The API of the admin backend to this backend

`api/tourist-internal-api.yaml` lists what the admin backend may ask:
`POST /internal/v1/attractions/{id}/danger`, `POST /internal/v1/vouchers/redeem`,
`GET /internal/v1/app-users`, `POST /internal/v1/app-users/{id}/deactivate` and
`/reactivate`, and `GET /internal/v1/status`. The build generates the interfaces
(`AttractionsApi`, `VouchersApi`, `AppUsersApi`, `StatusApi` in
`ro.upb.traveler.tourist.internalapi`) with a default method for each operation
that answers 501. One controller per interface is in package `internal`; a story
implements its operations by overriding the methods there. `status`, the danger
operation (see "Danger alerts and push") and the app-users operations (see "Data
protection and accounts") are implemented. `TouristInternalApiContractTest` (`mvn test -Dgroups=contract`)
checks that every operation is mapped and that the examples are valid.

### Session flow

1. The app logs in with authentik and calls `POST /auth/session` with the access
   token, right after login and on every cold start.
2. The backend looks up `app_users` by (issuer, subject). On the first login it
   inserts a row with status `profile_pending`. `last_login_at` is updated at
   most once an hour.
3. Answer: `{"userId": "...", "status": "profile_pending|active", "profileComplete": true|false}`.
   `profileComplete` is true when a `user_profiles` row exists. A deactivated
   account gets 403.
4. `POST /auth/logout` answers 204 and removes the user from the cache. The app
   revokes the refresh token in authentik itself. It works for every account,
   also deactivated or unknown ones.

### Account check on every request

`AccountStatusFilter` runs after the token check on every request except
`/auth/session`, `/auth/logout` and the public paths. It finds the user, answers
403 if the account is deactivated, and 403 with the detail "No session for this
account. Call POST /auth/session first." if the account was never created. The
backend does not create accounts silently: only `/auth/session` does.
The 403 is a problem+json with a machine-readable `code`: `ACCOUNT_DEACTIVATED`
(deactivated by an administrator or by a deletion request; also the answer of
`POST /auth/session`) or `ACCOUNT_UNKNOWN` (no such account, for example one that
was already erased). The mobile app signs the user out on these two codes only.

The status is cached in Redis under `user-status:{id}` for 60 seconds; a second
key `user-id:{issuer}|{subject}` (also 60 s) maps the token to the id. So a
deactivation takes up to 60 seconds to apply to a running session (logout applies
it at once). If Redis is down, a warning is logged and the database is read
instead; the Redis health check is switched off so the backend stays healthy.

### Current user in controllers

Declare a `CurrentUser` parameter:

```java
@GetMapping("/me/profile")
ProfileDto profile(CurrentUser user) {
  // user.id() is app_users.id, user.status() is PROFILE_PENDING or ACTIVE
}
```

It is only available on authenticated endpoints that go through the filter, so
the account is never deactivated there. Use `@AuthenticationPrincipal Jwt` for
the raw token.

### Roles

The tourist backend only serves tourists, so every account is a tourist and
there is no role table. The security context carries `ROLE_TOURIST`. Partners and
staff use the admin web app; their tokens have the `traveler-admin` audience and
never get past this backend's token check.

## Profile and phone verification

Code: packages `ro.upb.traveler.tourist.profile`, `.sms` and `.ratelimit`.

A new account is `profile_pending`. The app collects first name, last name and
phone number, sends an SMS code to the phone, and saves the profile with the
code. Saving makes the account `active`. All three endpoints work for
`profile_pending` and `active` accounts (not for deactivated ones).

### Endpoints

| Endpoint | Meaning |
| --- | --- |
| `POST /me/phone/send-code` `{"phone": "+40721234567"}` | Sends a code. 202 without a body: the code is never returned |
| `PUT /me/profile` `{firstName, lastName, phone, code, ageConfirmed, language}` | Verifies the code and saves the profile. 200 with the profile |
| `GET /me/profile` | The profile, or 404 `PROFILE_NOT_FOUND` before the first save |

The profile is `{userId, firstName, lastName, phone, language, pointsBalance, status}`.

Rules:

- The phone must be E.164 (`^\+[1-9]\d{7,14}$`). Spaces, dashes, dots and brackets
  are ignored, `00` is read as `+`, and the Romanian mobile format
  `07xx xxx xxx` becomes `+407xxxxxxxx`. Any other national format is refused:
  send `+` and the country code. The profile stores the E.164 form.
- Names are trimmed and must be 1 to 80 characters. `language` is `ro` or `en`;
  when missing it is `ro` for a new profile and unchanged for an existing one.
- `ageConfirmed` must be `true` (the app is for users aged 16 and over).
- A phone number belongs to one account only (unique `phone_e164`).
- A profile that exists is updated by the same `PUT`, also with another phone.
  The code is always required, so a change of name alone also needs a code.
- `PUT` saves the profile and activates the account in one transaction, and
  sets the verified and age timestamps to the time of the request. After the commit
  it removes the cached status, so the next request already sees `active`.
- A wrong code stores nothing and changes nothing else. A phone of another
  account is refused before the code is checked, so the code is not used up.

### Rate limits

`POST /me/phone/send-code` allows at most 5 codes per hour for one phone number
and 10 per hour for one account (every request counts for the account, also a
refused one, so an account cannot probe numbers faster than that). Both are fixed
one-hour windows in Redis (`rl:otp-phone:{phone}`, `rl:otp-user:{userId}`), class
`RedisRateLimiter`. Above the limit the answer is 429 with a `Retry-After`
header in seconds. If Redis is down the request fails (500): a limit is never
skipped silently. The gateway has its own rate limit on top.

### Errors

Errors are `application/problem+json` with the property `code`:

| Status | `code` | When |
| --- | --- | --- |
| 400 | `VALIDATION_FAILED` | A field is wrong. `errors` lists `{field, code}`: `REQUIRED`, `TOO_LONG`, `INVALID_LANGUAGE`, `PHONE_INVALID`, `CODE_INVALID` (code longer than 10), and `AGE_NOT_CONFIRMED` for `ageConfirmed` false or missing |
| 400 | `CODE_INVALID` | The code is wrong, the user may try again |
| 400 | `CODE_EXPIRED` | No active code: it timed out (10 minutes), was used, or was never sent. The user asks for a new code |
| 400 | `TOO_MANY_ATTEMPTS` | 5 wrong codes: the code is burned, the user asks for a new one |
| 400 | `MALFORMED_REQUEST` | The body is not valid JSON |
| 404 | `PROFILE_NOT_FOUND` | `GET /me/profile` before the profile exists |
| 409 | `PHONE_ALREADY_USED` | The phone belongs to another account |
| 429 | `RATE_LIMITED` | Too many codes, see `Retry-After` |
| 503 | `FEATURE_UNAVAILABLE` | `feature: profile` is off, or the SMS provider failed, timed out or its breaker is open (see Resilience and feature flags). Try again later |

### SMS provider

`SmsVerificationClient` is the interface to the provider, which creates and
checks the code (as Twilio Verify does), so the application never handles a
code itself:

```java
void sendCode(String phoneE164);
VerificationResult checkCode(String phoneE164, String code); // VALID, INVALID, EXPIRED, TOO_MANY_ATTEMPTS
```

`traveler.sms.provider` (`TRAVELER_SMS_PROVIDER`) selects the implementation.
There is no default: the application does not start when it is missing or
unknown. The values are `log` and `twilio`.

The **log provider** is for the test environment. It sends no SMS:

- the code has 6 digits (`SecureRandom`);
- Redis holds only a salted SHA-256 hash, in the hash `otp:{phone}`, for 10
  minutes; a new code replaces the old one;
- after 5 wrong attempts the code is burned; a right code works once;
- one WARN line is logged with the masked phone and the code.

**Production needs a real provider.** With the log provider anyone who can read
the log can verify any number.

The **twilio provider** (`TwilioVerifyClient`) uses the Twilio Verify v2 API
(`https://verify.twilio.com`) with HTTP Basic auth (API key SID and secret).
Twilio creates, stores and checks the code, so Redis is not used. Settings:

| Variable | Property | Value |
| --- | --- | --- |
| `TRAVELER_TWILIO_ACCOUNT_SID` | `traveler.sms.twilio.account-sid` | starts with `AC` |
| `TRAVELER_TWILIO_API_KEY_SID` | `...api-key-sid` | starts with `SK` |
| `TRAVELER_TWILIO_API_KEY_SECRET` | `...api-key-secret` | never logged |
| `TRAVELER_TWILIO_VERIFY_SERVICE_SID` | `...verify-service-sid` | starts with `VA` |

The application does not start when one is empty or has the wrong prefix; the
error names the variable. The `Locale` of the SMS is not sent (the client
interface does not know the user's language), so Twilio picks it. Calls have a
1 s connect and 2 s read timeout and the usual 3 s limit and `smsProvider`
breaker.

How Twilio answers map:

| Twilio | Result |
| --- | --- |
| send accepted (2xx) | 202 |
| check `approved` | `VALID` |
| check `pending` (wrong code), or 400 error 60200 about `Code` | `INVALID` |
| check 404 (expired, used or never sent), `expired`, `canceled` | `EXPIRED` |
| check 429, error 60202, or `max_attempts_reached` | `TOO_MANY_ATTEMPTS` |
| send 429 or error 60203 | 429 `RATE_LIMITED`, `Retry-After: 600` |
| 400 error 60200 about `To`, 21211, 21614, 403 error 60205 (landline) | 400 `VALIDATION_FAILED`, field `phone` code `PHONE_INVALID` |
| on send: 21608 (trial account, unverified number), 60410 (fraud guard block), 60605 (geo permission), any other 4xx except those of the last row | 400 `VALIDATION_FAILED`, field `phone` code `PHONE_NOT_REACHABLE` (not a breaker failure, so a few such tries never switch the profile feature off) |
| timeout, connection error, 5xx, 401, 403 permission errors (20403), 404 on send (bad service), unknown answer | failure: counts for the breaker, 503 `FEATURE_UNAVAILABLE` |

Only the last row counts for the circuit breaker. Cost: Twilio bills each
successful verification plus the SMS itself; every code sent costs money, so
the per-phone and per-account limits above also limit the bill.

Testers find the code in the log of the test stack:

```bash
docker compose logs tourist-backend | grep "SMS code"
```

The line looks like `SMS code for +4072****678: 123456 (log provider, ...)`.
The integration tests read the code the same way, from this log line.

## Location reports

`POST /me/location` (package `ro.upb.traveler.tourist.location`) takes the current
position of the signed-in tourist and answers 204.

```json
{"lat": 44.4268, "lon": 26.1025, "accuracyM": 12.5, "recordedAt": "2026-06-01T10:00:00Z"}
```

- `lat` -90..90, `lon` -180..180, `accuracyM` above 0 and at most 10000. A weak
  accuracy (above 50 m) is stored anyway: the app handles the WEAK and LOST states
  and the check-in checks the accuracy itself.
- `recordedAt` is the time of the fix on the device (ISO-8601) and is optional; it
  defaults to the server time. It is rejected with 400 when it is more than 2 minutes
  in the future or more than 10 minutes old (not clamped, so a wrong device clock is
  noticed and no stale position is shown as current).
- The app sends at most one fix every 5 seconds. Above 2 fixes per second for one
  user the answer is 429 with `Retry-After: 1`.
- Errors are `application/problem+json`: 400 invalid body, 401 no valid token, 403
  account unknown or deactivated.

### Redis keys

| Key | Value | Expires |
| --- | --- | --- |
| `pos:{userId}` | latest position, JSON `{lat, lon, accuracyM, recordedAt}` | 10 minutes |
| `pos-hist:{userId}` | time (epoch millis) of the last history row | 1 minute |
| `pos-rate:{userId}:{second}` | fixes received in that second | 2 seconds |

`LocationService.latestPosition(userId)` returns the `pos:` entry as an
`Optional<LatestPosition>` (empty after 10 minutes without a fix). Later features
(routes, danger alerts) use it; there is no endpoint for it.

Redis is best effort. When it fails a warning is logged and the request still gets
204: the rate limit is skipped, the latest position is not stored and the history
rule asks the database.

### History rule

The `locations` table keeps at most one position per user per minute. A fix is
inserted when the user's newest history row is a minute old or older, or there is
none. `pos-hist:{userId}` answers this without touching the database; when it is
missing (Redis restart or failure) the newest row is read from the index on
`(user_id, recorded_at)`. The row gets the `recordedAt` of the fix. Two requests of
the same user at the very same moment could both insert a row; the rate limit keeps
this rare and it is harmless.

### Cleanup job (P4)

`LocationCleanup` deletes `locations` rows older than 30 days, in statements of at
most 10,000 rows, until nothing is left to delete. ShedLock (table `shedlock`, lock
`locations-cleanup`) makes sure only one backend instance runs it.

| Property | Default |
| --- | --- |
| `traveler.location.cleanup.cron` | `0 30 3 * * *` (every night) |
| `traveler.location.cleanup.zone` | `Europe/Bucharest` |
| `traveler.location.cleanup.retention-days` | `30` |
| `traveler.location.cleanup.batch-size` | `10000` |
| `traveler.scheduling.enabled` | `true`; `false` turns off all scheduled jobs (tests call the job methods directly) |

## Attractions

Code: package `ro.upb.traveler.tourist.attractions`. All endpoints need an access
token of any tourist account. Errors are `application/problem+json`.

### `GET /attractions?lang=ro|en&version=N&lat=&lon=`

The attraction catalogue for the map. `lang` is `ro` (default) or `en`.

```json
{
  "version": 42000003,
  "attractions": [
    {
      "id": "0f8fad5b-d9cb-469f-a165-70867728950e",
      "status": "open",
      "location": {"lat": 45.36009, "lon": 25.54273},
      "pointValue": 10, "visitMinutes": 15,
      "dangerFlag": false, "dangerMessage": null, "dangerRadiusM": 100,
      "name": "Peleș Castle", "description": "...", "history": null,
      "photoUrl": "/attractions/0f8fad5b-.../photo?v=9a1c5e0b2f3d4c11",
      "claimed": false,
      "distanceM": 775.2
    }
  ]
}
```

- Removed attractions are left out. Closed ones stay with `status: "closed"`, so
  the app can show them as closed.
- `claimed` is true when the tourist has a row in `progress` for the attraction
  (a scan or a danger award; neither can be claimed again). It is read with one
  query per request.
- `photoUrl` is the photo endpoint below (relative to the backend), or `null`.
  The `v` parameter changes when the photo is replaced.
- `lat` and `lon` (both or none; latitude -90 to 90, longitude -180 to 180,
  otherwise 400) add `distanceM`, in meters, and sort the list by it. Without
  them the list is sorted by name and has no `distanceM`.

**Version and 304.** `version` in the answer is an opaque number. The app stores
it and sends it back as `version`. If it is still the current one the answer is
`304 Not Modified` with no body, and the app keeps what it has. The number
combines the catalogue version of the admin backend with the number of claims of
the tourist (`catalogue version * 1,000,000,000 + patch tag * 10,000 + claims`; the tag is 0 unless the cached catalogue was patched with a danger flag), because `claimed` is part
of the answer: a claim made on another device must not be hidden by a 304. Both
numbers only grow, so the combined number changes whenever one of them does. With
`lat` and `lon` the answer is always complete (a 200), because distances change
with every step. To get everything, or after a change of language, leave `version`
out.

### `GET /attractions/nearby?lat=&lon=&radiusM=&lang=`

For the highlight and the check-in shortcut: the attractions within `radiusM`
meters (default 50, 1 to 1000, otherwise 400) that are open, not claimed by the
tourist and not flagged as dangerous (a check-in there is refused), nearest first:

```json
{"radiusM": 50, "attractions": [{"id": "...", "distanceM": 12.3, "claimed": false, "...": "..."}]}
```

The items have the same fields as above. `lat` and `lon` are required.

### Distances

Distances come from PostGIS in the tourist database: `ST_Distance` on `geography`
(meters on the WGS 84 spheroid), one query for all attractions. The check-in uses
the same function for its 50 m rule (`DistanceRepository`).

### `GET /attractions/{id}/photo`

Streams the photo of the attraction from the object storage: `image/webp`,
`Cache-Control: public, max-age=86400`, and an `ETag` made from the photo key,
which changes when the photo is replaced (`If-None-Match` gets a 304 without
reading the object). 404 when the attraction is unknown, removed or has no photo,
or the object is missing; 503 when the storage is not configured or cannot be
reached (the rest of the backend keeps working).

The key of the photo comes from the cached catalogue. The photos are read with the
AWS SDK v2 S3 client (path-style requests, URL connection HTTP client, request and
response checksums only when required, like in the admin backend). The tourist
backend never writes or creates the bucket: the admin backend does.

### Caching and the admin backend

The catalogue comes from `GET /internal/v1/attractions` of the admin backend
(client generated from `api/internal-api.yaml`, called with a service token). Redis keys, one per language (`ro` and `en`, texts already chosen):

| Key | Expiry | Use |
| --- | --- | --- |
| `cache:attractions:{lang}` | 60 seconds | Served while it exists |
| `cache:attractions:last:{lang}` | none | Last copy ever received, served when the admin backend fails |

- When the fresh copy is missing, the **whole** catalogue is fetched (without
  `since`: with 10 to 100 attractions it is small, and a full copy needs no
  merging) and both languages are cached. A change made by an administrator
  reaches the app within about a minute.
- Timeouts of the call: 0.5 s to connect, 1 s to read (`TRAVELER_ADMIN_BACKEND_CONNECT_TIMEOUT`,
  `_READ_TIMEOUT`), so that a hung admin backend costs less than 2 s. After a failure the admin
  backend is not asked again for 10 seconds (`traveler.attractions.retry-backoff`), and
  while its circuit breaker is open (see Resilience) the call is not even tried.
- **Fallback.** If the admin backend cannot be reached or answers with an error,
  the last copy is served and a warning is logged. Only when there is no copy at
  all, the answer is `503` (ProblemDetail). If Redis is down, the admin backend is
  called on every request.
- Removing a cached attraction at once for a danger flag (`cache:attractions` is
  "cleared by a danger flag" in the spec) comes with the danger-flag work, not here.

## QR check-in

### `POST /claims`

Claims an attraction with the token of its QR code and the current GPS fix. Needs an access token of an
account with a complete profile.

```json
{"qrToken": "TRV1.<payload>.<signature>", "lat": 45.3599, "lon": 25.5427, "accuracyM": 8}
```

Answer `201`: `{"attractionId": "...", "pointsAwarded": 10, "pointsBalance": 120, "claimedAt": "2026-12-01T10:15:00Z"}`.
`pointsBalance` is the balance after the claim, so the app shows it at once.

Errors are `application/problem+json`. A refused check-in has a `code` property:

| Status | `code` | When |
| --- | --- | --- |
| 409 | `INVALID_CODE` | Bad format or signature, unknown or removed attraction, or a QR version that is not the attraction's current one (old printed codes) |
| 409 | `ALREADY_CLAIMED` | The account already has a claim for the attraction (a scan or a danger award), also when two scans race |
| 409 | `CLOSED` | The attraction is closed |
| 409 | `DANGEROUS` | The attraction has a danger flag |
| 409 | `WEAK_GPS` | `accuracyM` is above 50. The spec names no code for this case |
| 409 | `TOO_FAR` | The PostGIS distance (`ST_Distance` on geography) is above 50 m |
| 403 | `PROFILE_INCOMPLETE` | The account is `profile_pending`: the profile must be finished first |
| 503 | `QR_NOT_CONFIGURED` | `TRAVELER_QR_PUBLIC_KEY` is not set |

A bad body (missing field, `lat` or `lon` out of range, negative accuracy) is 400. A deactivated account gets 403
from the account filter before the controller runs.

Checks run in this order and the first failure decides: token and version, account, already claimed, closed,
dangerous, accuracy, distance. Accuracy and distance of exactly 50 are accepted.

There is no `Idempotency-Key`: the spec uses idempotency keys for the calls between the backends only. A retry of
a claim that went through answers `ALREADY_CLAIMED` and never awards twice; the app treats that answer after a
timeout as a success and reads the balance from `GET /attractions`.

### What one claim writes

In **one transaction** (the profile row is locked first, so scans of one account run one after the other):

1. `progress`: the claim, with the distance. The primary key (user, attraction) is the last guard against a race.
2. `points_ledger`: `+points`, reason `claim`.
3. `user_profiles.points_balance += points`.
4. `outbox_events`: the `claim` event (below).

Points are the attraction's `pointValue`, or the `pinned_points` when the attraction is a stop of the account's
active route of today (Europe/Bucharest); the route id is then stored in `progress` and the ledger. When that
was the last open stop of the route, the route is completed in the same transaction (see Routes).

The answer has two more fields: `routeCompleted` (true when this claim completed the route) and `bonusPoints`
(the route bonus that was added, 0 otherwise). `pointsBalance` includes the bonus. Older clients ignore them.

### Balance

The balance is read from the database, which is the source of truth: it changes in the claim transaction and the
answer of the claim carries it. The spec describes no cache for balances, so there is none (a cache would only
risk a wrong number). The claim count is part of the `version` of `GET /attractions`, so `claimed` is true
right after a claim and a client with the old version gets no 304.

### Outbox event

One row per claim in `outbox_events`, anonymous (no user id, no route, nothing that identifies the tourist):

| Column | Value |
| --- | --- |
| `event_id` | random UUID, the id the admin backend uses to count the event once |
| `type` | `claim` |
| `payload` | `{"attractionId": "<uuid>", "points": 10, "claimedAt": "<ISO-8601 UTC>"}` |
| `created_at`, `sent_at` | time of the claim, null until the sender job delivers it |

### Outbox sender

`OutboxSender` (P2) delivers the outbox to the statistics engine of the admin backend. ShedLock (table `shedlock`,
lock `outbox-sender`) makes only one backend instance run it.

- Every 5 seconds it reads the oldest unsent rows, at most 500, in order, with `for update skip locked`.
- It sends them in one batch to `POST /internal/v1/events` of the admin backend (client generated from
  [`api/internal-api.yaml`](../api/internal-api.yaml)). The event is `{eventId, type, occurredAt (created_at), payload}`.
- Reading, sending and marking happen in one transaction. The rows get `sent_at` only after a 200 answer whose
  `accepted + duplicates` equals the number of events sent.
- On any failure (connection error, timeout, non-200 answer, answer that does not add up) the rows stay unsent
  and a warning is logged. The next attempts wait 10 seconds, then 20, 40 and so on up to 5 minutes; the first
  success resets the wait. The admin backend counts an event id once, so sending a batch again after a lost
  answer is safe.
- Events carry no user identity. If a payload has a field that looks like a user identifier (`userId`, `email`,
  `sub`, ...), the batch is not sent and an error is logged. That row blocks the queue until it is fixed.
- Sent rows are not deleted yet.

| Property | Default |
| --- | --- |
| `traveler.outbox.interval` | `5s` (pause between two runs) |
| `traveler.outbox.batch-size` | `500` |
| `traveler.outbox.backoff` | `10s` (wait after the first failure; doubles) |
| `traveler.outbox.max-backoff` | `5m` |
| `traveler.scheduling.enabled` | `true`; `false` turns off all scheduled jobs (tests call the job methods directly) |

### QR key

The admin backend signs with `TRAVELER_QR_PRIVATE_KEY` (Ed25519, PKCS#8 DER in base64). This backend needs the
matching public key. Derive it with:

```bash
echo "$TRAVELER_QR_PRIVATE_KEY" | base64 -d | openssl pkey -inform DER -pubout -outform DER | base64 -w0
```

Set the output as `TRAVELER_QR_PUBLIC_KEY`. The code is `QrTokenVerifier`; the token format is
`TRV1.<payload>.<signature>` (16 bytes attraction id + 4 bytes big-endian QR version, base64url without padding;
signature over the ASCII string `TRV1.<payload>`).

## Routes

Code: package `routes` (`RouteGenerator` is the pure algorithm, `RouteService` the use cases, `RouteTracker` the part
that runs inside the claim transaction). All endpoints need a session.

### `POST /routes?lang=ro|en`

Body `{"lat": 45.36, "lon": 25.54, "durationMinutes": 30|60|120}`. It is also used for refresh and for a new
duration. Anything else is a 400.

Candidates: attractions of the cached catalogue that are open, not flagged as dangerous and not claimed by the
user (one query for the claimed ids, the catalogue comes from the cache; the algorithm runs in memory).

Algorithm (`RouteGenerator`): nearest neighbour. From the user's position it repeatedly picks the closest remaining
candidate. The time of a leg is the straight-line (haversine) distance times a detour factor of **1.3**, at a
walking speed of **4.5 km/h** (75 m/min), plus the `visitMinutes` of the attraction. A stop is added only if the
total stays within the duration; the first one that does not fit ends the route. At most **7** stops. For 100
attractions it takes well under a millisecond (a unit test checks it stays far below the 0.5 s of AC-14).

The new route **replaces** the active one, which is ended as `dismissed` (the schema has no `replaced` status), with
no penalty. Everything runs in one transaction with the profile row locked, like a claim.

Answer `201`:

```json
{
  "id": "…", "durationMinutes": 60, "totalMinutes": 50,
  "expiresAt": "2026-12-16T00:00:00+02:00", "stopsLeft": 3,
  "stops": [
    {"attractionId": "…", "order": 1, "pinnedPoints": 10, "location": {"lat": 45.36, "lon": 25.54},
     "name": "Peleș", "claimed": false}
  ],
  "reason": null
}
```

`totalMinutes` is the estimate of walking and visiting. `expiresAt` is the end of the local day
(Europe/Bucharest). `name` is in the language of `lang` (default `ro`) and is stored with the route.

**Nothing in reach** (no candidate fits the duration, or none is left): `200` with `stops: []`, `stopsLeft: 0`,
`id` and `expiresAt` null and `reason: "NO_ATTRACTIONS_IN_REACH"`. No route is stored and no event is written; the
previous active route is still ended, so the backend matches what the app shows. 503 when there is no catalogue at
all.

### `GET /routes/current`

The active route in the same shape, with `claimed` per stop (a stop is claimed when the user has a `progress` row
for it, a scan or, later, a danger award) and `stopsLeft`. `204` when there is none. Routes made before V5 may have
`totalMinutes` or `location` null.

### `DELETE /routes/current`

Dismisses the route at once: status `dismissed`, no confirmation, no penalty. Always `204`, also when there is no
route.

### Pinned stops (FR-18)

A route stores its stops in `route_stops` when it is generated: attraction id, order, `pinned_points`, `pinned_name`
and (V5) `lat` and `lon`. Edits of the attraction afterwards do not change the route or what a stop is worth: the
claim uses `pinned_points` while the route is active and not expired. Only a danger flag changes a route; that comes
with US-08 (`TODO(US-08)` in `RouteTracker`: award the points, insert the progress row, then call `onClaimed` so
the stop counts as done).

### Closed stops (AC-70)

A stop that an administrator closes after the route was made can still be claimed, at its pinned points, and
counts toward completion. `ClaimService` asks `RouteTracker.isActiveStop` before answering `CLOSED`. Closed
attractions that are not a stop of the active route still get `CLOSED`, dangerous ones `DANGEROUS`, and the QR
version check still applies.

### Expiry

A route is valid until the end of its local day (`route_date`, Europe/Bucharest, from the `Clock` bean). There is no
job: an active route of an earlier day is ended as `expired`, without penalty, whenever the user generates a route,
reads or dismisses it, or claims. A claim of the stop of an expired route is a normal claim at the current value.

### Claims and the bonus

A claim of a stop of the active route of today awards the pinned points and links the route. Claims of other
attractions do not touch the route, and stops can be claimed in any order. When the last open stop is claimed
(on the generation day), in the same transaction (`RouteTracker.onClaimed`):

1. `points_ledger`: `+bonus`, reason `route_bonus`, with the route id. The bonus is **50% of the sum of the pinned
   points of all stops, rounded down**; a bonus of 0 writes no ledger row.
2. `user_profiles.points_balance += bonus`.
3. The route gets status `completed` and `bonus_points`.
4. `outbox_events`: the `route_completed` event.

The claim answer then has `routeCompleted: true` and `bonusPoints`, so the app can show the completion screen.

### Route events

Anonymous rows in `outbox_events` (no user id, no route id, no names):

| Type | Payload |
| --- | --- |
| `route_generated` | `{"attractionIds": ["<uuid>", …], "durationMinutes": 60}` |
| `route_completed` | `{"attractionIds": ["<uuid>", …], "durationMinutes": 60, "bonusPoints": 30}` |

They are described in [`api/internal-api.yaml`](../api/internal-api.yaml).

## Rewards and vouchers

Spec 3.1.7, US-07. The tourist backend keeps no reward or partner tables: rewards and stores come from the admin
backend, vouchers live in the tourist database (`vouchers`, plus `V6` columns that copy the reward title and the
store name and address onto the voucher, so it still shows them when the reward is deactivated or the store removes
it; AC-50, AC-64).

### Reward catalogue

`RewardCatalogService` mirrors the attraction catalogue: the whole list is fetched with `GET /internal/v1/rewards`
(generated client, no `since`), mapped, and cached in Redis as `cache:rewards` (30 s) and `cache:rewards:last` (no
expiry). If the admin backend fails, the last copy is served and a warning is logged; with no copy at all the
endpoints answer 503. After a failure the admin backend is not asked again for 10 s (`traveler.rewards.retry-backoff`).
Deactivated rewards and rewards without an active store are dropped when the copy is made; the availability window
(`availableFrom`, `availableUntil`) is checked on every read. A change at the admin side reaches tourists within
about 30 s (AC-50); a removed reward is also refused at redemption once the copy is renewed. During an
admin outage the last copy is used, so a removal only shows after the admin backend is back.

### `GET /rewards`

```json
{
  "pointsBalance": 200,
  "rewards": [
    {"id": "...", "title": "Free coffee", "description": "...", "pointCost": 150, "voucherValidDays": 30,
     "affordable": true, "missingPoints": 0,
     "locations": [{"partnerId": "...", "name": "Cafe Central", "address": "...", "location": {"lat": 45.64, "lon": 25.59}}]}
  ]
}
```

Cheapest first. The balance is read from the database (never cached). `missingPoints` is 0 when `affordable`.

### `POST /vouchers`

Body `{"rewardId": "<uuid>", "partnerId": "<uuid>"}`; `partnerId` is only needed when the reward is offered at several
stores. Header `Idempotency-Key` (optional, 1 to 128 characters). Answer 201:

```json
{"id": "...", "rewardId": "...", "rewardTitle": "Free coffee",
 "store": {"partnerId": "...", "name": "Cafe Central", "address": "..."},
 "pointsSpent": 150, "status": "issued", "issuedAt": "...", "expiresAt": "...",
 "qrToken": "TRVV1.<payload>.<signature>", "pointsBalance": 50}
```

`RedemptionRecorder` does everything in ONE transaction:

1. `select ... from user_profiles for update`: redemptions and claims of one account run one after the other, so
   parallel requests cannot overspend.
2. A known `Idempotency-Key` returns the first voucher (below) and writes nothing.
3. Balance below the cost: 409 `NOT_ENOUGH_POINTS` with `pointCost`, `pointsBalance` and `missingPoints`. Nothing was
   written, so there is nothing to undo.
4. Insert the voucher (`issued_at` and `expires_at = issued_at + voucherValidDays`, in whole seconds, hash of the
   token), a `points_ledger` row (`-cost`, reason `redemption`, `voucher_id`), decrease the balance, insert an
   anonymous `redemption` outbox event, record the idempotency key.

The reward is read from the cache before the transaction starts, so no database connection waits for the admin
backend. A request only needs Redis (or the database fallback of the catalogue), one lock and five small writes, well
inside the 2 s of AC-32; the integration test asserts it.

| Status | `code` | When |
| --- | --- | --- |
| 400 | `PARTNER_REQUIRED` | the reward is at several stores and no `partnerId` was sent |
| 400 | none | no `rewardId`, a body that is not valid, a bad `Idempotency-Key` |
| 403 | `PROFILE_INCOMPLETE` | the account has no profile yet |
| 409 | `NOT_ENOUGH_POINTS` | balance below the cost (the spec's name; `missingPoints` says how much) |
| 409 | `REWARD_UNAVAILABLE` | unknown, deactivated or out-of-window reward, no store, or a store that does not offer it |
| 409 | `IDEMPOTENCY_KEY_REUSED` | the key was used for another reward or store |
| 503 | `VOUCHERS_NOT_CONFIGURED` / none | no signing key / no rewards cached and the admin backend is down |

#### Idempotency

The key is stored per tourist (`processed_requests.idempotency_key = redeem:<userId>:<key>`) with the voucher id, in
the same transaction. A retry gets 201 again with the same voucher and the header `Idempotent-Replayed: true`, even if
the balance is lower or the reward was deactivated since. The token is not stored there: it is made again from the
voucher. The existing rows of `processed_requests` are deleted after 7 days (spec).

### The QR token

`TRVV1.<payload>.<signature>` (`VoucherSigner`): the payload is the base64url of the voucher id, the partner id (16
bytes each) and the expiry in epoch seconds (8 bytes); the signature is Ed25519 over the ASCII string
`TRVV1.<payload>`, with `TRAVELER_VOUCHER_SIGNING_KEY`. The database keeps only `sha256(token)` in
`vouchers.token_hash` (the column is unique and is what the partner scan looks up).

Why signed and not random: the voucher list has to show the QR code again at any time, but the database must not hold
a usable token. Ed25519 is deterministic, so the same voucher always gives the same token and the list makes it again;
a copy of the database yields no usable voucher. The 512-bit signature cannot be guessed or forged without the key,
and a scan is only accepted when its hash is in the database, so even a leaked key forges nothing. The payload lets the
admin backend refuse a voucher of another store without a call (spec 6.1.8.1.1). It holds no user data.

Generate the key with `openssl genpkey -algorithm ed25519 -outform DER | base64 -w0` (see `infra/test/.env.example`).
A new key changes the token of every voucher, so keep it. The partner scan is verified here with the same key (see
below); the admin backend needs no key.

### `GET /me/vouchers`

The vouchers of the tourist, newest first (`issuedAt`), same fields as above (without `pointsBalance`) and `usedAt`.
`status` is `used` when `usedAt` is set, `expired` when `expiresAt` has passed, else `issued`; there is no job, the
date decides. `qrToken` is only present for `issued` vouchers.

### The partner scan: `POST /internal/v1/vouchers/redeem`

Called by the admin backend when a partner scans a voucher (contract: `../api/tourist-internal-api.yaml`,
`VouchersInternalController`, `VoucherScanService`; needs a service token like the rest of `/internal/**`).
Body `{"qrToken", "partnerId"}`, optional `Idempotency-Key`. It runs in one transaction (AC-33):

1. The token is verified without the database (`VoucherSigner.verify`): shape, Ed25519 signature and payload. Ed25519
   is deterministic, so the token is made again from its own payload with the signing key and must be identical
   (compared in constant time); the admin backend needs no key. Not ours: `INVALID_VOUCHER`. A token made for
   another store than `partnerId`: `WRONG_STORE`.
2. The row is found by `sha256(token)` (`token_hash`, unique) and locked with `select ... for update`, so two scans of
   one voucher run one after the other. No row, or a row with another id than the signed one: `INVALID_VOUCHER`.
3. A known `Idempotency-Key` (saved in `processed_requests` as `scan:<key>` by the first scan) for the same voucher
   returns the first answer again, even after the voucher has expired. A key saved for another voucher is not a
   replay: the scan is a normal one.
4. `WRONG_STORE` when the row belongs to another store, `VOUCHER_USED` when `used_at` is set (a used voucher that has
   expired since is still reported as used), `VOUCHER_EXPIRED` when `expires_at` has passed (the instant itself counts
   as expired).
5. Otherwise `used_at` is set once (`update ... where used_at is null`) and the key is saved. There is no `status`
   column: a voucher is used when `used_at` is set.

Answer 200 `{"voucherId", "rewardId", "rewardTitle", "pointsSpent", "issuedAt", "usedAt"}`, no tourist identity. The
refusals are 409 `application/problem+json` with `code` `INVALID_VOUCHER`, `WRONG_STORE`, `VOUCHER_USED` (with
`usedAt`) or `VOUCHER_EXPIRED` (with `expiresAt`); a blank token or a missing partner is 400 `INVALID_REQUEST`; no
signing key is 503. Nothing else is written: no points, no ledger row, no outbox event. The scan reads only the voucher
row, so a voucher stays valid when its reward is deactivated or removed from the store. The token is never logged and
never in an answer.

Tests: `VoucherSignerTest` (verification), `VoucherScanServiceTest`, `VouchersInternalControllerTest`, and
`VoucherScanIT` (PostgreSQL: used, expired, wrong store, invalid, eight scans at once give exactly one success,
idempotent replay).

### Outbox event

One `redemption` row in `outbox_events` per voucher, anonymous: `{"rewardId": "<uuid>", "partnerId": "<uuid>",
"points": 150}`. No user id and no voucher id. The sender delivers it like the claim events; the admin backend records
it, and counts it in `stats_reward_daily` for the statistics of the store.

## Danger alerts and push (US-09)

Code: package `danger` (the flow and the alert check), `push` (providers and device tokens). Migration `V7`
adds the table `danger_alerts` and `routes.created_at`.

### `POST /internal/v1/attractions/{id}/danger` (admin backend only, service token)

Body `{"dangerFlag", "dangerMessage", "dangerRadiusM"}`, answer `{"affectedTourists", "pointsAwarded"}`
(`400 INVALID_REQUEST`, `404 ATTRACTION_NOT_FOUND`; contract in `api/tourist-internal-api.yaml`).

1. The cached catalogue is evicted (the last copy stays as the fallback) and read again from the admin backend, so the
   next `GET /attractions` shows the flag. If the admin backend does not answer, the old copy is patched with the
   requested state and cached again. Check-ins are refused for a flagged attraction (`DANGEROUS`) and new routes leave
   it out, both from this copy.
2. `DangerRecorder` runs ONE transaction: it stores the alert (`danger_alerts`), then for every active route of today
   that has the attraction as a stop the user has not claimed it inserts a `progress` row (source `danger_award`), a
   `points_ledger` row (reason `danger_award`, the points pinned in the route), updates the balance (profile row
   locked, like a claim) and calls `RouteTracker.onClaimed`, which completes the route with the 50% bonus when it was
   the last stop. `route_completed` goes to the outbox; no `claim` event is written, because a danger award is not a
   visit. Routes of an earlier day are expired and get nothing.
3. After the commit the tourists who got points are notified (below). A failed push is logged and never fails the call.
4. `pointsAwarded` is the total of the stop points; the route bonus is not counted in it.

Clearing the flag evicts the cache again, marks the alert cleared and takes no points back. The call is idempotent by
state: the same state again awards nothing and sends nothing (the `Idempotency-Key` is not stored). Changing only
the message or the radius updates the alert and its `flaggedAt`.

`DangerReconciler` (every 10 s, ShedLock, `traveler.danger.reconcile-interval`) reads the catalogue fresh (the 60 s
cache is dropped first, the 10 s back-off after an admin failure and the circuit breaker still apply, so a down admin
backend is not hammered) and compares it with `danger_alerts`, applying every difference the same way. So a flag the
admin backend could not deliver (status `pending` there) is applied within about 20 s, with the points and the pushes.

A catalogue patched with a flag (or a cleared flag) gets a different `version` than the unpatched one: the admin
version is kept and a tag from the danger state of the attractions (CRC-32, same on every node) is added, so a phone
with the old version gets `200` with the flag instead of `304`, and clearing the flag changes the version again.

### `GET /routes/current/alerts?since=<ISO instant>`

The app polls it every 15 s during an active route. `200 {"alerts": [...], "serverTime"}`, `204` when there is no
active route of today, `400` for a bad `since`. An alert is returned while its attraction is flagged and is a stop of
the active route, with `attractionId`, `name` (language of the profile), `dangerMessage`, `dangerRadiusM`, `location`,
`flaggedAt` and `pointsAwarded` (0 when the stop was already claimed).

- With `since`: alerts with `flaggedAt` after it.
- **Without `since`** (the first poll): only alerts flagged after the active route was made (`routes.created_at`),
  never a warning from before the route.
- `serverTime` is five seconds in the past on purpose: an alert is stamped when its transaction starts and shows up
  when it commits, so a poll in between must not miss it. The app can see an alert twice and shows it once per
  `attractionId` and `flaggedAt`.
- If a danger award completes the route, the route is no longer active and the check answers 204; the tourist still
  gets the push, and the red area comes from the catalogue.

### `PUT /me/device-token`, `DELETE /me/device-token?token=`

`PUT` body `{"platform": "android"|"ios", "token": "<up to 4096 characters>"}` answers 204 (upsert by token; a token
registered for another account moves to this one). `DELETE` removes the token of the caller (204 also when unknown).
Tokens go with the account (cascade).

### Push providers

`traveler.push.provider` (env `TRAVELER_PUSH_PROVIDER`, default `log`) picks the `PushSender`; an unknown or blank
value stops the startup, like the SMS provider.

| Provider | What it does |
| --- | --- |
| `log` | Test environment. One INFO line per push: user id, platform and the masked token (`****` and the last 4 characters). Nothing is sent. |
| `fcm` | Firebase Cloud Messaging HTTP v1 (reaches iOS through APNs). Needs `TRAVELER_PUSH_FCM_SERVICE_ACCOUNT_JSON`, the content of the service account key file; without it the startup fails. |

The push has title "Atenție: <name>" or "Warning: <name>" (language of the profile), body the warning and data
`{"type": "danger", "attractionId": "..."}`, high priority. On Android the notification names the channel
`android.notification.channel_id` = `safety_alerts` ("Safety alerts" / "Alerte de siguranță", created by the app), so it
is shown with high importance in the background. `FcmPushSender` signs the service account JWT with the JDK,
keeps the access token until a minute before it expires and treats 404 `UNREGISTERED` as a dead token (the row is
deleted). Keys and tokens are never logged. `FcmPushSenderTest` runs it against a fake HTTP server.

## Data protection and accounts

Code: package `ro.upb.traveler.tourist.account` (and `internal` for the admin
backend's calls). Requirements: AC-43 (deletion within 30 days), AC-44 (data
export), AC-52 (a deactivated account loses access within 1 minute).

### Data export (`POST /me/export`)

| Call | Answer |
| --- | --- |
| `POST /me/export` | 202 `{"exportId", "status": "queued"}`. If an export is already queued or running, that one is returned |
| `GET /me/exports` | `[{"exportId", "status", "requestedAt", "completedAt", "expiresAt", "downloadUrl"}]`, newest first, without expired ones. `status` is `queued`, `running`, `ready` or `failed`; `downloadUrl` (`/me/exports/{id}/file`) only when `ready` |
| `GET /me/exports/{id}/file` | Streams the JSON file (`Content-Disposition: attachment`) to its owner. 404 for anyone else, 409 `EXPORT_NOT_READY`, 410 `EXPORT_EXPIRED`, 503 when the storage is down |

The job `ExportJob` (ShedLock `data-export`) runs every 5 seconds, takes up to 5
queued rows of `data_exports` and writes the package. The AC allows 30 days; it
finishes within seconds. A failed export is queued again and fails for good after
3 attempts; one that has been running for more than 10 minutes is queued again.
The package is JSON only (no PDF): the AC and the spec ask for JSON.

The file is `exports/{userId}/{exportId}.json` in the object storage (the bucket
of `traveler.s3.*`, written with the same key the photos are read with) and is
kept for 7 days (`expires_at`). `ExportCleanupJob` (hourly, ShedLock
`data-export-cleanup`) deletes the files and rows of expired exports, and the
rows of exports that failed more than 7 days ago.

What the JSON holds (`formatVersion` 1): `account` (id, status, created, last
login), `profile` (name, phone, age confirmation, language, points balance; null
without a profile), `pointsLedger`, `claims`, `routes` with their `stops`,
`vouchers`, `locations` of the last 30 days and `deviceTokens`. Left out on
purpose: the token hash of a voucher, the sign-in identity at authentik, and the
full device tokens (only `tokenMasked`, the last 4 characters). The outbox events
carry no user identity and are not part of it.

### Account deletion (`DELETE /me`)

`DELETE /me` answers 202 `{"deletionScheduledFor": <instant>}`. It deactivates the
account at once (status `deactivated`, the cached status is dropped, so the app
is refused on its next request and `POST /auth/session` answers 403) and stores
the time in `app_users.deletion_requested_at` (migration V8). Asking again keeps
the first time. The app signs the user out; it should also revoke the refresh
token itself, like on logout.

`AccountErasureJob` (daily at 03:30 UTC, ShedLock `account-erasure`) deletes the
accounts whose request is older than `traveler.account.deletion-grace-period`
(7 days by default, always less than 30):

1. The export files of the account (`exports/{userId}/`) are deleted from the
   object storage. If the storage cannot be reached the account is kept and the
   next run tries again, so no file is left behind.
2. The `app_users` row is deleted; the foreign keys' cascades delete the profile,
   device tokens, routes and stops, claims, locations, vouchers, points ledger and
   export requests. A test checks every table that references `app_users`, found
   in the catalogue, so a table added later is covered as long as it has
   `on delete cascade`.
3. An account with an export that is still running is skipped until it finishes.
4. The sign-in identity at authentik (name, email, login) is deleted after the
   row, through the admin backend (`DELETE /internal/v1/identities/{subject}`,
   `api/internal-api.yaml`): this backend has no authentik token, the admin
   backend's service account has. The OIDC subject (the authentik user uuid) is
   written to `pending_identity_deletions` (migration V9: `oidc_subject`,
   `queued_at`, nothing else) in the same statement that deletes the row, and is
   deleted from it only after the admin backend answered 204 (it also answers 204
   for a user that is already gone). If the admin backend or authentik is down
   (or the circuit is open) the subject stays and every run tries again; a
   subject queued more than `traveler.account.identity-deletion-warn-after`
   (`TRAVELER_ACCOUNT_IDENTITY_DELETION_WARN_AFTER`, 3 days) ago is logged as a
   warning at every run. A 409 (the admin backend refuses staff, superusers and
   service accounts) or a subject that is not a uuid is logged as an error and
   dropped, not retried. The call has its own client (read timeout 15 s,
   `TRAVELER_ACCOUNT_IDENTITY_DELETION_READ_TIMEOUT`) and does not use the
   `adminBackend` circuit breaker, so a slow deletion cannot switch off the
   catalogue. Nothing is queued or deleted before the grace period has passed.

What stays: the `outbox_events` (the statistics events carry no user identity,
and a payload with an identity is refused by the sender) and `processed_requests`.
Backups that contain the data expire within 30 days (spec, section 8). The
total is: grace period (7 days) plus at most the days the identity provider is
unreachable; with the warning after 3 days someone has time to act within 30.

There is no `POST /me/deletion/cancel`: a deactivated account is refused by
`AccountStatusFilter` on every path, and an exception for one path would let
accounts that an administrator deactivated through. The grace period is therefore
only a safety margin; set `TRAVELER_ACCOUNT_DELETION_GRACE_PERIOD=0d` to erase at
the next daily run.

### Deactivation by the admin backend

`GET /internal/v1/app-users`, `POST .../{id}/deactivate` and `.../reactivate`
(see `api/tourist-internal-api.yaml`; service token of the admin backend).

- The list matches `query` (case-insensitive, part of the text) against the first
  name, last name and account id, newest first. It returns only id, status,
  dates, names and `phoneMasked`: `+40712345123` is `+40 7** *** 123`, other
  numbers show the last 3 digits only. No email, points, location or routes.
- Deactivation sets `app_users.status` to `deactivated` and then drops
  `user-status:{id}` from Redis (`AuthService.evictStatus`). The next request reads
  the database and gets 403. If the eviction fails (Redis flaky), the 60 second
  TTL ends the session at the latest: within 1 minute. Reactivation sets `active`
  (`profile_pending` without a profile) and drops the cache too. Both are
  idempotent and change a status only, so the `Idempotency-Key` header is not
  needed. Reactivation does not undo a deletion request: that account stays
  `deactivated` and is erased.
- Logs hold account ids only, never names, phone numbers or tokens.

### Refresh tokens after a deactivation or deletion (design decision)

This backend has no authentik API token. The only authentik call it causes is
the deletion of an erased tourist's identity, through the admin backend (see
"Account deletion"). The AC ("open sessions end within 1 minute") is met without
revoking: every request is checked against the account status (cache of 60
seconds), and an access token (15 minutes) or a refresh token of a deactivated
account is useless, because the refresh only produces a new access token that
`AccountStatusFilter` refuses with 403, and `POST /auth/session` answers 403.
Revoking the refresh tokens in authentik is a defence in depth that is **not
done yet** (TODO in `AccountService`). What it needs:

- The admin backend's service account (US-13) calls authentik, so the revocation
  belongs there: `AuthentikClient` gets `revokeRefreshTokens(userPk)` (authentik
  API `/api/v3/oauth2/refresh_tokens/` filtered by user, or `setActive(pk,
  false)`, which the client already has, because a deactivated authentik user
  cannot refresh) and the tourist deactivation calls it after the tourist
  backend answered.
- The admin backend must know the authentik user of a tourist. The tourist
  backend stores only `(oidc_issuer, oidc_subject)` and the contract does not
  return them. Either the "Traveler app" provider uses the user UUID as subject
  (and the contract returns it), or the contract gets a field for it.
- For deletion through `DELETE /me` (no admin involved) the tourist backend would
  need to ask the admin backend, or have its own authentik token with the
  permission to delete refresh tokens of the tourist provider's users.
- The authentik service account needs permission on the users of the tourist
  group (today it manages the staff groups). That is a blueprint change.

## Resilience and feature flags

NFR-06 and AC-39: when a dependency fails, the feature that needs it is switched
off and marked "temporarily unavailable" in the app, and everything else keeps
working. Three parts: circuit breakers, a health monitor, and the feature flags.

### Circuit breakers

Resilience4j (`resilience4j-spring-boot3`). One breaker per dependency, all with
the same settings in `application.yml` (`resilience4j.circuitbreaker`):

| Breaker | Calls | Timeouts |
| --- | --- | --- |
| `adminBackend` | catalogue, rewards, events, status (the generated client; a service token that cannot be fetched counts as a failure) | 0.5 s connect, 1 s read, token call 0.5 s |
| `objectStorage` | photo reads and the health check (S3) | 2 s connect, 10 s read, 20 s per call; 2 s for the check |
| `smsProvider` | phone verification: sending a code and checking it (`ResilientSmsVerificationClient` wraps whichever provider `traveler.sms.provider` selects) | 3 s per call (the call is interrupted), then it counts as a failure |

- The window is the last 10 calls. From 3 calls on, the breaker opens at 50 %
  failures (connection errors, timeouts, answers 5xx; 4xx and a missing photo
  do not count) or 80 % slow calls (over 2 s, 3 s for storage and SMS).
- **Open** for 30 s: calls fail at once (`CallNotPermittedException`), without
  a connection. Then it turns **half-open** by itself (no call is needed) and lets
  2 trial calls through: both fine closes it, a failing one opens it again.
- Open breaker, what the callers do: the catalogue and the rewards serve the last
  known copy (`cache:attractions:last:*`, `cache:rewards:last`, see above) and
  check-in and routes keep working on it; the event outbox waits with its backoff;
  a photo answers 503. The partner scan of the admin backend answers 502 at once.
- Where to see the state: `GET /actuator/health/resilience` shows the state of
  every breaker. An open breaker does not make `/actuator/health` DOWN. The
  gateway does not publish `/actuator`, so this stays internal.
- A failing, timed out or refused SMS call ends as `SmsUnavailableException`, and the
  profile endpoints answer `503 FEATURE_UNAVAILABLE` with `feature: profile` at once
  (a wrong code is an answer of the provider and does not count as a failure).
- To put a new external call behind a breaker, take `registry.circuitBreaker(name)`
  from the `CircuitBreakerRegistry` and wrap the call with `executeSupplier`
  (or add `CircuitBreakerInterceptor` to its `RestClient`, first in the chain).

### Feature flags

Table `feature_flags` (`key`, `enabled`, `reason`, `updated_at`). Keys: `checkin`,
`routes`, `marketplace`, `vouchers`, `profile`, `alerts`. A key without a row is on.
`FeatureFlagService` keeps the table in memory for 3 s, so reading a flag costs
nothing; if the table cannot be read, every flag is reported off ("database").

An endpoint marked `@RequiresFeature(Feature.X)` answers `503` with code
`FEATURE_UNAVAILABLE` (and `feature`, `Retry-After: 10`) while `x` is off, and its
handler does not run. The mapping (a method-level annotation wins over the one on
the class):

| Feature | Endpoints |
| --- | --- |
| `checkin` | `POST /claims` |
| `routes` | `POST /routes`, `GET /routes/current`, `DELETE /routes/current` (the whole route controller) |
| `alerts` | `GET /routes/current/alerts` (its own controller: it follows `alerts`, not `routes`, although the path is under `/routes`) |
| `marketplace` | `GET /rewards`, `POST /vouchers` |
| `vouchers` | `GET /me/vouchers` |
| `profile` | `POST /me/phone/send-code`, `PUT /me/profile` (both need the SMS provider) |

Not guarded on purpose: `GET /me/profile` only reads the database (the Profile tab
keeps showing name, phone and points while SMS is down), and the app does not need
it to start or sign in: `POST /auth/session` answers `profileComplete`. Also never
guarded: `POST /auth/session`, `POST /auth/logout`, `GET /features`, the attractions,
the location report, the account endpoints and the internal APIs.

### `GET /features`

Any signed-in tourist, also one whose profile is not complete. Answered from memory.

```json
{"flags": [{"key": "checkin", "enabled": true, "reason": null}, ... ],
 "updatedAt": "2026-12-20T10:00:05Z"}
```

`reason` is `null` while the feature is on; when it is off it is `unavailable` (a
failing dependency) or `maintenance` (set by hand). The details are in the table
and the log, not in the answer.

### Health monitor

`HealthMonitor` runs every 5 s (ShedLock `health-monitor`, one instance at a time).
It probes the dependencies in parallel, reads the breaker states and writes the
flags. A flag is only written when it changes. The mapping, in `Dependency` and here:

| Dependency down | Watched through | Flags off |
| --- | --- | --- |
| Admin backend | status call, `adminBackend` breaker | none: the catalogue and the rewards are served from the last copy, so marketplace and check-in keep working |
| Redis | ping | none: falls back to the database |
| Object storage | bucket check, `objectStorage` breaker | none: only the photo endpoint answers 503 (there is no `photos` key) |
| SMS provider | `smsProvider` breaker (opens after failing or timed out sends and checks) | `profile`: no code can be sent and the profile cannot be saved |
| Push provider | not watched | none: alerts are polled, push is a bonus |
| Tourist database | the flags cannot be read | all (the backend is unhealthy then anyway) |

A dependency is down when its probe fails or its breaker is open; a half-open
breaker counts as up, so the flag comes back when the 30 s are over, and goes off
again if the trial calls fail. Failure is noticed in one run (5 s) and the flag is
written in the same run; recovery takes at most about 30 s plus one run, well
inside the minute. The app polls `GET /features` every 60 s and on errors.

Limits: breaker states are per instance, and only the instance that holds the
lock runs the monitor. With one instance (today) that is exact. The SMS breaker only
moves when the SMS client calls it, so while `profile` is off no calls reach the
provider: the breaker turns half-open on its own after 30 s, the flag comes back
within one monitor run, and the next two verifications are the trial (good: the
breaker closes; bad: it opens and the flag goes off again). With the `log` provider
the code is kept in Redis, so a Redis outage also opens this breaker.

### Switching a flag by hand

A flag whose reason starts with `manual:` is never changed by the monitor, on or
off. There is no endpoint on this backend (the admin backend's `PUT /admin/features`
changes the flags of the admin backend only); use SQL:

```sql
-- switch off, with a note
insert into feature_flags (key, enabled, reason, updated_at)
values ('marketplace', false, 'manual: partner maintenance until 14:00', now())
on conflict (key) do update
set enabled = excluded.enabled, reason = excluded.reason, updated_at = now();

-- hand it back to the monitor
delete from feature_flags where key = 'marketplace';
```

The apps see the change within about 3 s (cache) plus their poll.

## Endpoints

- `POST /auth/session`, `POST /auth/logout`: see Authentication
- `POST /me/phone/send-code`, `PUT /me/profile`, `GET /me/profile`: see Profile and phone verification
- `POST /me/location`: see Location reports
- `GET /attractions`, `GET /attractions/nearby`, `GET /attractions/{id}/photo`: see Attractions
- `POST /claims`: see QR check-in
- `POST /routes`, `GET /routes/current`, `DELETE /routes/current`: see Routes
- `GET /rewards`, `POST /vouchers`, `GET /me/vouchers`: see Rewards and vouchers
- `GET /routes/current/alerts`, `PUT` and `DELETE /me/device-token`: see Danger alerts and push
- `POST /internal/v1/attractions/{id}/danger`: see Danger alerts and push
- `POST /me/export`, `GET /me/exports`, `GET /me/exports/{id}/file`, `DELETE /me`: see Data protection and accounts
- `GET /features`: see Resilience and feature flags
- `/actuator/health`: health, including the database; `/actuator/health/resilience`: circuit breaker states (internal)
- `/v3/api-docs`: OpenAPI description
- `/swagger-ui.html`: browsable OpenAPI description
