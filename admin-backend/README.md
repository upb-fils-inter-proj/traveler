# admin-backend

Backend of the [`admin-web/`](../admin-web) app (Spring Boot 3 / Java 21).

It has its own PostgreSQL 16 + PostGIS database and talks to
[`tourist-backend/`](../tourist-backend) only over the private network.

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

Access tokens come from the "Traveler admin" OAuth2 provider in authentik:

| Variable | Meaning |
| --- | --- |
| `TRAVELER_SECURITY_ISSUER` | Issuer of the provider, exactly as in the `iss` claim |
| `TRAVELER_SECURITY_JWK_SET_URI` | JWKS URL of the provider |
| `TRAVELER_SECURITY_AUDIENCE` | Required audience, default `traveler-admin` |

Calls between the backends use service tokens of authentik (client credentials):

| Variable | Meaning |
| --- | --- |
| `TRAVELER_INTERNAL_AUTH_ISSUER`, `_JWK_SET_URI`, `_AUDIENCE` | Check of `/internal/**`: issuer and JWKS of `traveler-tourist-backend`, audience default `traveler-tourist-backend` |
| `TRAVELER_INTERNAL_AUTH_PERMIT_ALL` | `true` switches that check off, for local development only (default `false`) |
| `TRAVELER_SERVICE_CLIENT_TOKEN_URI`, `_CLIENT_ID`, `_CLIENT_SECRET` | This backend as a client of the tourist backend: token endpoint of authentik, `traveler-admin-backend` and its secret. Without a secret calls carry no token |
| `TRAVELER_TOURIST_BACKEND_BASE_URL`, `_CONNECT_TIMEOUT`, `_READ_TIMEOUT` | Address of the tourist backend (default `http://tourist-backend:8080`) and the timeouts of the calls (default 1s and 5s) |

Without an issuer and a JWKS URL every token is rejected. The provider's subject
mode must be the user's UUID (`sub_mode: user_uuid`), because the role is looked
up in `staff_users` by issuer and subject.

Photos are kept in S3-compatible object storage (path-style requests):
`TRAVELER_S3_ENDPOINT`, `TRAVELER_S3_REGION` (default `us-east-1`),
`TRAVELER_S3_BUCKET`, `TRAVELER_S3_ACCESS_KEY` and `TRAVELER_S3_SECRET_KEY`. The
bucket is created at start if it is missing. While the storage is not configured
or cannot be reached, the application still runs and the photo endpoints answer
503.

The QR codes carry a token signed with Ed25519. `TRAVELER_QR_PRIVATE_KEY` is the
private key, PKCS#8 DER in base64; without it the QR code PDF answers 503. Make one
with:

```bash
openssl genpkey -algorithm ed25519 -outform DER | base64 -w0
```

The tourist backend verifies the tokens with the matching public key
(`openssl pkey -inform DER -pubout` on the decoded private key). Keep the private
key out of the repository.

### authentik admin API

Staff accounts are created and managed through the admin API of authentik. The
service account `traveler-admin-backend-api` needs these permissions only: view,
add and change users (`authentik_core.view_user`, `add_user`, `change_user`),
reset user password (`authentik_core.reset_user_password`, for setup links),
view groups, and add or remove members of the two staff groups
(`authentik_core.view_group`, `add_user_to_group`, `remove_user_from_group`).

| Variable | Meaning |
| --- | --- |
| `TRAVELER_AUTHENTIK_API_URL` | Internal API address with `/api/v3`, e.g. `http://authentik-server:9000/api/v3` |
| `TRAVELER_AUTHENTIK_API_TOKEN` | Token of the service account |
| `TRAVELER_AUTHENTIK_ADMIN_GROUP` | Group of city administrators and Traveler Administration, default `traveler-administrators` (2FA required) |
| `TRAVELER_AUTHENTIK_PARTNER_GROUP` | Group of partners, default `traveler-partners` |
| `TRAVELER_AUTHENTIK_PUBLIC_URL` | Address staff use in the browser; setup links are moved to it, because authentik builds them from the host of the API request |
| `TRAVELER_AUTHENTIK_SETUP_LINK_DURATION` | How long a setup link works, default `days=1` (authentik format, e.g. `hours=12`) |

authentik cannot limit these permissions to staff users, so the backend refuses
(409 `PROTECTED_ACCOUNT`, nothing written) to deactivate, move between groups or
create a recovery link for an authentik user that is a superuser (`akadmin`) or a
service account, and to create a staff account with their email or username.

The default brand of authentik must have a recovery flow, because the API request
arrives on the internal host. Without the API URL and token the staff endpoints
that need authentik answer 502. Requests to authentik time out after 5 seconds.

The first Traveler Administration account cannot be created through the API.
Add it with SQL (the subject is the authentik user's UUID and the issuer is the
value of `TRAVELER_SECURITY_ISSUER`); after that, staff are managed in the app:

```sql
insert into staff_users (oidc_issuer, oidc_subject, email, role)
values ('<issuer URL>', '<authentik user UUID>', '<email>', 'traveler_admin');
```

## Endpoints

- `/actuator/health`: health, including the database
- `/v3/api-docs`: OpenAPI description
- `/swagger-ui.html`: browsable OpenAPI description
- `/admin/me`: the signed-in staff member (any role)
- `/admin/attractions`: attraction management (`city_admin` and `traveler_admin`)
- `/admin/staff`: staff accounts and roles (`traveler_admin`), see below
- `/admin/partners`, `/admin/rewards`, `/admin/reward-removals`: partner stores, rewards and the removal history (`traveler_admin`), see below
- `/admin/my-store`: the partner's own store and rewards (`partner`), see below
- `/admin/statistics`, `/admin/statistics/rewards`: statistics (`city_admin` and `traveler_admin`; the second one `traveler_admin` only), see Statistics
- `/internal/v1/...`: the internal API for the tourist backend
  ([`api/internal-api.yaml`](../api/internal-api.yaml)), private network only

## Event inbox and statistics

`POST /internal/v1/events` receives the anonymous events of the outbox of the tourist
backend (P2) in batches of at most 500. It answers `{"accepted": n, "duplicates": m}`.

- Idempotent: the `eventId` of every event is stored in `inbox_events`. In one
  transaction per batch each id is inserted with `on conflict do nothing`; an id that is
  already there is a duplicate and changes nothing. A batch sent twice, or two batches
  sent at the same time, count each event once.
- Statistics (P3): the counters are updated when the batch is received, in the same
  transaction as the inbox insert, for each event seen for the first time. The day is
  the Europe/Bucharest day of `occurredAt`.
  - `claim`: +1 `claims` in `stats_attraction_daily` for `attractionId`.
  - `route_generated`: +1 `route_inclusions` for each distinct id in `attractionIds`, and
    +1 `generated` in `stats_routes_daily`.
  - `route_completed`: +1 `completed` in `stats_routes_daily`.
  - `redemption`: +1 `redemptions` and `points` added to `points_spent` in
    `stats_reward_daily` for `rewardId` and `partnerId`.
  - An unknown attraction, reward or store, or a route or redemption payload without
    valid ids, is recorded and logged but not counted, so a batch is never rejected
    forever.
- Why not the hourly job of the spec: `inbox_events` keeps only the id, type and time of
  an event, not the payload (no attraction, reward or store). An hourly job would have
  nothing to group, and the payload is only available while the batch is received.
  Counting in the same transaction also makes the numbers exact (an event is counted if
  and only if its id is recorded) and current, not up to one hour late.
- Errors: 400 for an unknown `type`, an empty batch, more than 500 events, a claim
  without `attractionId` and `points`, or a payload with a user identity field
  (`userId`, `email`, `sub`, ...). A rejected batch records nothing.
- Like the rest of the internal API it needs a service token of the tourist backend
  (see Internal API) and is reachable on the private network only.

## Statistics

Two read-only endpoints, summed from the daily tables only (`stats_attraction_daily`,
`stats_reward_daily`, `stats_routes_daily`), so the cost depends on the number of days
and attractions, not on the number of events (AC-53, 3 s; the integration test reads a
year of data for 100 attractions in well under 500 ms). They return aggregated numbers
only: the tables hold no user, so there is nothing personal to leak (AC-54).

`GET /admin/statistics?attractionId=&from=&to=` (`city_admin`, `traveler_admin`)

```json
{"from": "2026-11-01", "to": "2026-11-30",
 "attractions": [{"attractionId": "...", "name": "Peles Castle", "claims": 7, "routeInclusions": 2}],
 "days": [{"day": "2026-11-01", "claims": 0, "routeInclusions": 0, "redemptions": 0,
           "routesGenerated": 0, "routesCompleted": 0}],
 "totals": {"claims": 7, "routeInclusions": 2, "redemptions": 2, "pointsSpent": 300,
            "routesGenerated": 6, "routesCompleted": 4}}
```

- `from` and `to` are ISO dates, inclusive, Bucharest days. Default: the last 30 days
  ending today. At most 366 days; a backwards or longer range is 400 (`errors[].field`).
  A `from` or `to` that is not a date, or an `attractionId` that is not a UUID, is 400.
- `attractionId` is optional (all attractions). An unknown one is 404. It narrows the
  attraction list, `claims` and `routeInclusions`. Redemptions and routes are not tied
  to an attraction, so `redemptions`, `pointsSpent` and the route counts always cover
  everything.
- `days` has one entry for every day of the range, zeros included. `attractions` lists
  every attraction that is not removed, and removed ones only with activity in the range.
  `name` is the English name, or the Romanian one when there is none.

`GET /admin/statistics/rewards?from=&to=` (`traveler_admin`): redemptions per reward and
store, the most redeemed first, same range rules:
`{"from","to","rewards":[{"rewardId","title","partnerId","storeName","redemptions","pointsSpent"}],"totals":{"redemptions","pointsSpent"}}`.
Rewards without redemptions in the range are not listed.

Migration `V7` adds `stats_routes_daily` and indexes on `day` for the two other summary
tables (their primary keys start with the attraction or reward, so range scans over all
attractions need them). `StatisticsRepository` has no dependency on the web layer and
`stats_reward_daily` has a `(partner_id, day)` index, so the statistics of a single store
can reuse it.

## Who may use what

The rules are one table in `SecurityConfig`. A path under `/admin` that no rule
names is denied to everybody, and `AdminAccessMatrixTest` fails for any mapped
endpoint that has no decision in its table.

| Path | partner | city_admin | traveler_admin |
| --- | --- | --- | --- |
| `/admin/me` | yes | yes | yes |
| `/admin/attractions/**` | no | yes | yes |
| `/admin/staff/**` | no | no | yes |
| `/admin/partners/**` | no | no | yes |
| `/admin/rewards/**` | no | no | yes |
| `/admin/reward-removals` | no | no | yes |
| `/admin/my-store/**` | own store only | no | no |
| `/admin/statistics` | no | yes | yes |
| `/admin/statistics/rewards` | no | no | yes |

The role comes from `staff_users`, looked up on every request without a cache, so
a deactivated account loses access on its next request. A token without an active
staff row gets 403.

## Staff endpoints

All answer errors as `application/problem+json`; 409 answers carry a `code`
(`EMAIL_TAKEN`, `ACCOUNT_DEACTIVATED`, `SELF_CHANGE`, `PROTECTED_ACCOUNT`).

| Request | Answer |
| --- | --- |
| `GET /admin/staff?includeDeactivated=false` | `{"items": [account]}` sorted by email; `name` is null when authentik does not answer |
| `GET /admin/staff/{id}` | account, 404 |
| `POST /admin/staff` `{"email","name","role"}` | 201 `{"account", "setupLink"}`, 409 `EMAIL_TAKEN`, 400 |
| `PUT /admin/staff/{id}/role` `{"role"}` | account; 409 for a deactivated account or your own role |
| `PUT /admin/staff/{id}/status` `{"status"}` | account; 409 when you deactivate yourself |
| `POST /admin/staff/{id}/setup-link` | `{"setupLink"}`, a new one-time link; 409 for a deactivated account |

An account has `id`, `email`, `name`, `role`, `status`, `twoFactorRequired` (true
for `city_admin` and `traveler_admin`), `createdAt` and `lastLoginAt`. The email
is stored in lower case. The setup link is returned once and never stored or
logged. Each change writes one `audit_log` row (`staff.create`, `staff.role`,
`staff.status`, `staff.setup-link`) without the link. If authentik does not
answer, the answer is 502 and nothing is written. Creating a partner account does
not create the partner store.

## Partner stores, rewards and removals

Only Traveler
Administration creates and edits rewards (FR-11); a partner never does. Errors
are `application/problem+json`; 409 answers carry a `code`.

Traveler Administration:

| Request | Answer |
| --- | --- |
| `GET /admin/partners?includeDeactivated=false` | `{"items": [partner]}` sorted by store name |
| `GET /admin/partners/{id}` | partner, 404 |
| `POST /admin/partners` | Onboards a store, see below. 201 `{"partner", "setupLink"}` |
| `PUT /admin/partners/{id}` | Edits name, address, location and contact email |
| `PUT /admin/partners/{id}/status` `{"status"}` | `active` or `deactivated`; a deactivated store leaves the locations of every reward. The login account is not touched: use `/admin/staff/{id}/status` |
| `GET /admin/rewards?includeDeactivated=false` | `{"items": [reward]}` sorted by title, each with its `assignments` |
| `POST /admin/rewards` | Title, description, `pointCost`, `voucherValidDays`, optional `availableFrom`/`availableUntil` and `partnerIds` |
| `PUT /admin/rewards/{id}` | Same fields without `partnerIds` |
| `PUT /admin/rewards/{id}/status` `{"status"}` | `active` or `deactivated` (issued vouchers stay valid) |
| `POST /admin/rewards/{id}/assignments` `{"partnerIds"}` | Adds stores; a store that removed the reward gets it again |
| `POST /admin/rewards/{id}/assignments/{partnerId}/removal` `{"reason"}` | Takes the reward away from one store |
| `GET /admin/reward-removals?partnerId=&rewardId=` | Every assignment that is removed now, newest first, with the reason and who removed it |

Onboarding (`POST /admin/partners`) takes the store (`storeName`, `address`,
`location`, optional `contactEmail`) and exactly one of `newAccount`
(`{"email", "name"}`) or `staffUserId` (an existing, active partner account that
has no store yet). With `newAccount` the staff service creates the partner
account (authentik user, group `traveler-partners`, `staff_users` row) and the
answer holds the setup link, shown once. If the store cannot be saved after the
account was created, the account is deactivated again; its email stays taken, so
reactivate it with `/admin/staff/{id}/status` and attach the store with
`staffUserId`.

Partner (the store is always the one of the signed-in account; no endpoint takes
a store id):

| Request | Answer |
| --- | --- |
| `GET /admin/my-store` | the store; 404 `NO_STORE` when the account has none |
| `GET /admin/my-store/rewards` | `{"items": [...]}`: the store's rewards, active and removed |
| `POST /admin/my-store/rewards/{rewardId}/removal` `{"reason"}` | Removes the reward from this store only. The reason needs at least 10 characters after trimming (400 otherwise). 404 when the reward is not offered at the store, 409 `ALREADY_REMOVED` or `STORE_DEACTIVATED` |

Codes: `EMAIL_TAKEN`, `NOT_A_PARTNER`, `ACCOUNT_DEACTIVATED`, `STORE_EXISTS`,
`PARTNER_DEACTIVATED`, `ALREADY_REMOVED`, `STORE_DEACTIVATED`, `NO_STORE`.

Versions: every change that the tourist backend can see (the reward, its status,
an assignment, or the name, address, location or status of a store that offers
it) gives the affected rewards the next value of `reward_version_seq`. Each
change writes one `audit_log` row: `partner.create|update|status`,
`reward.create|update|status|assign|assignment-removed`. Removals are only
changed in `reward_assignments`; vouchers live in the tourist database and are
not touched.

## Internal API

`/internal/**` has its own filter chain (ordered before the one of `/admin`) and its own
decoder: only a token of authentik's `traveler-tourist-backend` client is accepted (exact
issuer, JWKS and audience from `traveler.internal-auth.*`). A staff token gets 401 there,
and a service token gets 401 on `/admin`. `traveler.internal-auth.permit-all` is only for
local development. In tests, `ServiceTokens` (package `testsupport`) marks a request as
sent by the tourist backend or signs real tokens.

### Calls to the tourist backend

The admin backend calls the tourist backend through a client generated from
`../api/tourist-internal-api.yaml` (package `ro.upb.traveler.admin.touristclient`; beans
`StatusApi`, `AttractionsApi`, `VouchersApi`, `AppUsersApi` from `TouristBackendClientConfig`).
`ServiceTokenProvider` and `ServiceTokenInterceptor` (package `serviceauth`) add a service
token to every call: a client-credentials token from `traveler.service-client.*` (2 second
timeouts), kept until 30 seconds before it expires and replaced once after a 401. If
authentik cannot be reached the call fails with `ServiceTokenException`.
`TouristBackendClientContractTest` checks every operation against the YAML.

### Tourists to admin: rewards and attractions

`GET /internal/v1/rewards?since=` (contract in `../api/internal-api.yaml`) answers
`{"version", "rewards": [...]}` with the rewards whose version is greater than
`since`. Each reward has `status` (`active` or `deactivated`), title, description,
`pointCost`, `voucherValidDays`, `availableFrom`/`availableUntil` and
`locations`: the stores where it is offered now (active assignment at an active
store) with `partnerId`, `name`, `address` and `location`. Deactivated rewards
and rewards without a location are returned too, so caches can drop them. Removal
reasons and contact emails are never sent. `GET /internal/v1/attractions` works
the same way for attractions. The contract test (`InternalApiContractTest`,
`mvn test -Dgroups=contract`) checks every answer against the YAML.
