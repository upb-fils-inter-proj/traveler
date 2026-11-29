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
| `SPRING_DATA_REDIS_HOST`, `_PORT`, `_PASSWORD` | Redis of the account status and attraction caches (default `localhost:6379`, no password) |
| `TRAVELER_QR_PUBLIC_KEY` | Ed25519 public key that checks the QR tokens, base64 of the X.509 SubjectPublicKeyInfo DER (44 bytes). Without it `POST /claims` answers 503 |
| `TRAVELER_VOUCHER_SIGNING_KEY` | Ed25519 private key that signs the QR tokens of vouchers, base64 of the PKCS#8 DER. Without it `POST /vouchers` answers 503 |
| `TRAVELER_INTERNAL_AUTH_ISSUER`, `_JWK_SET_URI`, `_AUDIENCE` | Service token check on `/internal/**`: issuer and JWKS of `traveler-admin-backend`, audience default `traveler-admin-backend` |
| `TRAVELER_INTERNAL_AUTH_PERMIT_ALL` | `true` switches that check off, for local development only (default `false`) |
| `TRAVELER_SERVICE_CLIENT_TOKEN_URI`, `_CLIENT_ID`, `_CLIENT_SECRET` | This backend as a client of the admin backend: token endpoint of authentik, `traveler-tourist-backend` and its secret. Without a secret calls carry no token |
| `TRAVELER_S3_ENDPOINT` | Address of the S3-compatible object storage with the attraction photos, e.g. `http://object-storage:9000` |
| `TRAVELER_S3_REGION` | Region for request signing, default `us-east-1` |
| `TRAVELER_S3_BUCKET`, `TRAVELER_S3_ACCESS_KEY`, `TRAVELER_S3_SECRET_KEY` | Bucket and key of the storage (same names as in the admin backend). The key can read and write: the photos are read, the data exports are written under `exports/` |
| `TRAVELER_ACCOUNT_DELETION_GRACE_PERIOD` | Days between `DELETE /me` and the erasure of the account, default `7d`; the backend refuses to start with 30 days or more |
| `TRAVELER_ACCOUNT_EXPORT_RETENTION` | How long a finished data export can be downloaded, default `7d` |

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
(2 second timeouts), keeps it until 30 seconds before it expires, and a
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
implements its operations by overriding the methods there. `status` and the
app-users operations (see "Data protection and accounts") are implemented. `TouristInternalApiContractTest` (`mvn test -Dgroups=contract`)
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
(client generated from `api/internal-api.yaml`, called with a service token). Redis keys, one per language (`ro` and `en`, texts already chosen):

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

## Rewards and vouchers

Spec 3.1.7, US-07. The tourist backend keeps no reward or partner tables: rewards and stores come from the admin
backend, vouchers live in the tourist database (`vouchers`, plus `V6` columns that copy the reward title and the
store name and address onto the voucher, so it still shows them when the reward is deactivated or the store removes
it; AC-50, AC-64).

### Reward catalogue

`RewardCatalogService` mirrors the attraction catalogue: the whole list is fetched with `GET /internal/v1/rewards`
(generated client, no `since`), mapped, and cached in Redis as `cache:rewards` (60 s) and `cache:rewards:last` (no
expiry). If the admin backend fails, the last copy is served and a warning is logged; with no copy at all the
endpoints answer 503. After a failure the admin backend is not asked again for 10 s (`traveler.rewards.retry-backoff`).
Deactivated rewards and rewards without an active store are dropped when the copy is made; the availability window
(`availableFrom`, `availableUntil`) is checked on every read. A change at the admin side reaches tourists within
about 60 s (AC-50).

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
`vouchers.token_hash` (the column is unique and is what the partner scan will look up).

Why signed and not random: the voucher list has to show the QR code again at any time, but the database must not hold
a usable token. Ed25519 is deterministic, so the same voucher always gives the same token and the list makes it again;
a copy of the database yields no usable voucher. The 512-bit signature cannot be guessed or forged without the key,
and a scan is only accepted when its hash is in the database, so even a leaked key forges nothing. The payload lets the
admin backend refuse a voucher of another store without a call (spec 6.1.8.1.1). It holds no user data.

Generate the key with `openssl genpkey -algorithm ed25519 -outform DER | base64 -w0` (see `infra/test/.env.example`).
A new key changes the token of every voucher, so keep it. The admin backend will need the matching public key when
the partner scan is built.

### `GET /me/vouchers`

The vouchers of the tourist, newest first (`issuedAt`), same fields as above (without `pointsBalance`) and `usedAt`.
`status` is `used` when `usedAt` is set, `expired` when `expiresAt` has passed, else `issued`; there is no job, the
date decides. `qrToken` is only present for `issued` vouchers.

### Not built yet: the partner scan

A partner scans the voucher in the admin web app, the admin backend calls `POST /internal/vouchers/redeem` here with
the token hash, the partner id and an idempotency key, and the voucher is set to used once (AC-33: a second scan is
rejected, an expired voucher is rejected). That belongs to a later story; the schema is ready (`token_hash` unique,
`used_at`, `expires_at`, `partner_id`). See the TODO in `VoucherRepository`.

### Outbox event

One `redemption` row in `outbox_events` per voucher, anonymous: `{"rewardId": "<uuid>", "partnerId": "<uuid>",
"points": 150}`. No user id and no voucher id. The sender delivers it like the claim events; the admin backend records
it (statistics come with its later aggregation task).

## Endpoints

- `GET /attractions`, `GET /attractions/nearby`, `GET /attractions/{id}/photo`: see above
- `POST /claims`: see QR check-in
- `GET /rewards`, `POST /vouchers`, `GET /me/vouchers`: see Rewards and vouchers
- `POST /auth/session`, `POST /auth/logout`: see above
- `POST /me/export`, `GET /me/exports`, `GET /me/exports/{id}/file`, `DELETE /me`: see Data protection and accounts
- `/actuator/health`: health, including the database
- `/v3/api-docs`: OpenAPI description
- `/swagger-ui.html`: browsable OpenAPI description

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
the time in `app_users.deletion_requested_at` (migration V7). Asking again keeps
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

What stays: the `outbox_events` (the statistics events carry no user identity,
and a payload with an identity is refused by the sender) and `processed_requests`.
Backups that contain the data expire within 30 days (spec, section 8).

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

This backend has no authentik API token, and this branch adds no authentik
permissions. The AC ("open sessions end within 1 minute") is met without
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
