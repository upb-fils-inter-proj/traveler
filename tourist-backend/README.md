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
| `TRAVELER_S3_ENDPOINT` | Address of the S3-compatible object storage with the attraction photos, e.g. `http://object-storage:9000` |
| `TRAVELER_S3_REGION` | Region for request signing, default `us-east-1` |
| `TRAVELER_S3_BUCKET`, `TRAVELER_S3_ACCESS_KEY`, `TRAVELER_S3_SECRET_KEY` | Bucket and key of the storage (same names as in the admin backend) |
| `TRAVELER_SMS_PROVIDER` | How phone verification codes are sent. Required, no default. The only value is `log` (test environment) |

Without an issuer and a JWKS URL every token is rejected (401). In the test
environment the compose file sets them; the backend reads the keys from
`authentik-server` over the `authentik-edge` network.

## Authentication

Same approach as the admin backend: a Spring Security OAuth2 resource server
checks signature, expiry, exact issuer and audience. Tokens of the
`traveler-admin` provider have another audience and are rejected. Errors are
`application/problem+json`. Everything is authenticated except
`/actuator/health/**`, `/v3/api-docs/**`, `/swagger-ui/**`, `/swagger-ui.html`
and `/internal/**` (only reachable on the private network; the gateway answers
404 for it).

Code: package `ro.upb.traveler.tourist.auth`.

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
unknown. The only value is `log`.

The **log provider** is for the test environment. It sends no SMS:

- the code has 6 digits (`SecureRandom`);
- Redis holds only a salted SHA-256 hash, in the hash `otp:{phone}`, for 10
  minutes; a new code replaces the old one;
- after 5 wrong attempts the code is burned; a right code works once;
- one WARN line is logged with the masked phone and the code.

**Production needs a real provider.** With the log provider anyone who can read
the log can verify any number. To add Twilio Verify: write a class that
implements `SmsVerificationClient` (send with the Verify API, map its check
result to `VerificationResult`), add its name to the switch in `SmsConfig`, and
read its credentials from `traveler.sms.*` / environment variables. Nothing
else changes.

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
the tourist (`catalogue version * 1,000,000 + claims`), because `claimed` is part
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
(client generated from `api/internal-api.yaml`; no token yet, service tokens come
with EN-04). Redis keys, one per language (`ro` and `en`, texts already chosen):

| Key | Expiry | Use |
| --- | --- | --- |
| `cache:attractions:{lang}` | 60 seconds | Served while it exists |
| `cache:attractions:last:{lang}` | none | Last copy ever received, served when the admin backend fails |

- When the fresh copy is missing, the **whole** catalogue is fetched (without
  `since`: with 10 to 100 attractions it is small, and a full copy needs no
  merging) and both languages are cached. A change made by an administrator
  reaches the app within about a minute.
- Timeouts of the call: 1 s to connect, 2 s to read. After a failure the admin
  backend is not asked again for 10 seconds (`traveler.attractions.retry-backoff`).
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
active route of today (Europe/Bucharest); the route id is then stored in `progress` and the ledger. Route
completion and its bonus come with the route work (TODO in `ClaimRecorder`).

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

The batch sender job and the admin inbox are separate tasks of EN-12.

### QR key

The admin backend signs with `TRAVELER_QR_PRIVATE_KEY` (Ed25519, PKCS#8 DER in base64). This backend needs the
matching public key. Derive it with:

```bash
echo "$TRAVELER_QR_PRIVATE_KEY" | base64 -d | openssl pkey -inform DER -pubout -outform DER | base64 -w0
```

Set the output as `TRAVELER_QR_PUBLIC_KEY`. The code is `QrTokenVerifier`; the token format is
`TRV1.<payload>.<signature>` (16 bytes attraction id + 4 bytes big-endian QR version, base64url without padding;
signature over the ASCII string `TRV1.<payload>`).

## Endpoints

- `POST /auth/session`, `POST /auth/logout`: see Authentication
- `POST /me/phone/send-code`, `PUT /me/profile`, `GET /me/profile`: see Profile and phone verification
- `POST /me/location`: see Location reports
- `GET /attractions`, `GET /attractions/nearby`, `GET /attractions/{id}/photo`: see Attractions
- `POST /claims`: see QR check-in
- `/actuator/health`: health, including the database
- `/v3/api-docs`: OpenAPI description
- `/swagger-ui.html`: browsable OpenAPI description
