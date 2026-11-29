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
| `TRAVELER_S3_ENDPOINT` | Address of the S3-compatible object storage with the attraction photos, e.g. `http://object-storage:9000` |
| `TRAVELER_S3_REGION` | Region for request signing, default `us-east-1` |
| `TRAVELER_S3_BUCKET`, `TRAVELER_S3_ACCESS_KEY`, `TRAVELER_S3_SECRET_KEY` | Bucket and key of the storage (same names as in the admin backend) |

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

## Endpoints

- `GET /attractions`, `GET /attractions/nearby`, `GET /attractions/{id}/photo`: see above
- `POST /claims`: see QR check-in
- `POST /routes`, `GET /routes/current`, `DELETE /routes/current`: see Routes
- `POST /auth/session`, `POST /auth/logout`: see above
- `/actuator/health`: health, including the database
- `/v3/api-docs`: OpenAPI description
- `/swagger-ui.html`: browsable OpenAPI description
