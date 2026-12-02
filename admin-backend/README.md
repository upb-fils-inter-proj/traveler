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
| `TRAVELER_TOURIST_BACKEND_VOUCHER_CONNECT_TIMEOUT`, `_VOUCHER_READ_TIMEOUT` | Timeouts of the partner voucher scan only (default 400ms and 1500ms, so the scan answers within 2 s) |
| `TRAVELER_HEALTH_INTERVAL` | How often the health monitor runs, default `5s` |
| `TRAVELER_FEATURES_CACHE_TTL` | How long the feature flags are kept in memory, default `3s` |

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
| `TRAVELER_AUTHENTIK_PARTNER_GROUP` | Group of partners (scan vouchers, statistics; no 2FA), default `traveler-partners` |
| `TRAVELER_AUTHENTIK_PARTNER_ADMIN_GROUP` | Group of partner admins (also manage the rewards of their store; 2FA required), default `traveler-partner-admins` |
| `TRAVELER_AUTHENTIK_PUBLIC_URL` | Address staff use in the browser; setup links are moved to it, because authentik builds them from the host of the API request |
| `TRAVELER_AUTHENTIK_SETUP_LINK_DURATION` | How long a setup link works, default `days=1` (authentik format, e.g. `hours=12`) |

authentik cannot limit these permissions to staff users, so the backend does it:
every lookup of an authentik user (`AuthentikUser.requireTravelerStaff()`) accepts
only a user whose `path` is exactly `users/traveler-staff` and that is neither a
superuser nor a service account. Any other user is refused with 409, nothing is
written: `PROTECTED_ACCOUNT` for a superuser (`akadmin`) or a service account,
`NOT_A_STAFF_ACCOUNT` for every other path (a tourist, another authentik admin).
This covers role and status changes, setup links and creating a staff account
with the email or username of such a user (it is refused, never merged).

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

- `/actuator/health`: health, including the database; `/actuator/health/resilience`: circuit breaker states (internal)
- `/v3/api-docs`: OpenAPI description
- `/swagger-ui.html`: browsable OpenAPI description
- `/admin/me`: the signed-in staff member (any role)
- `/admin/attractions`: attraction management (`city_admin` and `traveler_admin`), danger flags see below
- `/admin/staff`: staff accounts and roles (`traveler_admin`), see below
- `/admin/partners`, `GET /admin/rewards`, `/admin/reward-removals`: partner stores, the read-only list of all rewards and the removal history (`traveler_admin`), see below
- `/admin/my-store`: the own store, voucher scan and statistics (`partner` and `partner_admin`); the rewards of the store (`partner_admin` only), see below
- `/admin/statistics`, `/admin/statistics/rewards`: statistics (`city_admin` and `traveler_admin`; the second one `traveler_admin` only), see Statistics
- `/admin/tourists`: search, deactivate and reactivate tourist accounts (`traveler_admin`), see below
- `/admin/features`: the feature flags of this backend (`traveler_admin`), see Resilience and feature flags
- `/internal/v1/...`: the internal API for the tourist backend
  ([`api/internal-api.yaml`](../api/internal-api.yaml)), private network only

## Event inbox and statistics

`DELETE /internal/v1/identities/{subject}` deletes the authentik identity of a tourist whose
account the tourist backend erased (US-10, AC-43; the tourist backend has no authentik token).
`subject` is the uuid of the authentik user (the app provider uses `sub_mode: user_uuid`).
Tourists have no authentik path of their own, so the user is recognised by what it is not: a
superuser, a service account, a user in `users/traveler-staff` or a member of one of the two staff
groups is refused with 409 (`PROTECTED_ACCOUNT` or `STAFF_ACCOUNT`) and never deleted
(`AuthentikUser.requireTourist`). A user that is already gone answers 204, so the call is
repeatable; 400 for a subject that is not a uuid; 503 `IDENTITY_PROVIDER_UNAVAILABLE` when
authentik does not answer. It needs the service token of the tourist backend like the rest of
`/internal/**`, and the permission `authentik_core.delete_user` for the service account
(`infra/test/DEPLOY.md`). Only the subject is logged for a refusal, never a name or email.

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
  The partner statistics (`/admin/my-store/statistics`) read the `redemption` rows of
  `stats_reward_daily` (per store, reward and day).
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
attractions need them). `StatisticsRepository` serves both views: the admin queries above
and the queries of the partner's own store (`storeRewardTotals`, `storeRedemptionsPerDay`,
`StoreStatisticsService`), which use the `(partner_id, day)` index of `stats_reward_daily`.

## Who may use what

The rules are one table in `SecurityConfig`. A path under `/admin` that no rule
names is denied to everybody, and `AdminAccessMatrixTest` fails for any mapped
endpoint that has no decision in its table.

| Path | partner | partner_admin | city_admin | traveler_admin |
| --- | --- | --- | --- | --- |
| `/admin/me` | yes | yes | yes | yes |
| `/admin/attractions/**` | no | no | yes | yes |
| `/admin/staff/**` | no | no | no | yes |
| `/admin/partners/**` | no | no | no | yes |
| `GET /admin/rewards/**` (read only, no write endpoint) | no | no | no | yes |
| `/admin/reward-removals` | no | no | no | yes |
| `GET /admin/features` | yes | yes | yes | yes |
| `/admin/features/**` (details, switching) | no | no | no | yes |
| `/admin/tourists/**` | no | no | no | yes |
| `/admin/my-store` | own store only | own store only | no | no |
| `/admin/my-store/vouchers/redeem` | own store only | own store only | no | no |
| `/admin/my-store/statistics` | own store only | own store only | no | no |
| `/admin/my-store/rewards/**` | no | own store only | no | no |
| `/admin/statistics` | no | no | yes | yes |
| `/admin/statistics/rewards` | no | no | no | yes |

The role comes from `staff_users`, looked up on every request without a cache, so
a deactivated account loses access on its next request. A token without an active
staff row gets 403.

## Staff endpoints

All answer errors as `application/problem+json`; 409 answers carry a `code`
(`EMAIL_TAKEN`, `ACCOUNT_DEACTIVATED`, `SELF_CHANGE`, `PROTECTED_ACCOUNT`, `NOT_A_STAFF_ACCOUNT`).

| Request | Answer |
| --- | --- |
| `GET /admin/staff?includeDeactivated=false` | `{"items": [account]}` sorted by email; `name` is null when authentik does not answer |
| `GET /admin/staff/{id}` | account, 404 |
| `POST /admin/staff` `{"email","name","role","partnerId"}` | 201 `{"account", "setupLink"}`, 409 `EMAIL_TAKEN`, 400. `partnerId` (the store) is required for `partner` and `partner_admin` and not allowed for the other roles; 404 for an unknown store, 409 `STORE_DEACTIVATED` |
| `PUT /admin/staff/{id}/role` `{"role","partnerId"}` | account; 409 for a deactivated account or your own role. Between `partner` and `partner_admin` the store is kept; a move to a role without a store clears it; a move to a partner role from another role needs `partnerId` |
| `PUT /admin/staff/{id}/status` `{"status"}` | account; 409 when you deactivate yourself |
| `POST /admin/staff/{id}/setup-link` | `{"setupLink"}`, a new one-time link; 409 for a deactivated account |

The roles are `partner`, `partner_admin`, `city_admin` and `traveler_admin`. The
admin backend puts each user in exactly one authentik group by role
(`traveler-partners`, `traveler-partner-admins`, `traveler-administrators` for both
administrator roles). An account has `id`, `email`, `name`, `role`, `status`,
`twoFactorRequired` (true for every role but `partner`), `partnerId` and `storeName`
(the store of the two partner roles, else null), `createdAt` and `lastLoginAt`. The email
is stored in lower case. The setup link is returned once and never stored or
logged. Each change writes one `audit_log` row (`staff.create`, `staff.role`,
`staff.status`, `staff.setup-link`) without the link. If authentik does not
answer, the answer is 502 and nothing is written. A store has many staff accounts
(`staff_users.partner_id`); a store is created with its first partner admin, see below.

## Partner stores, rewards and removals

Every reward belongs to exactly one store (`rewards.partner_id`), and only that store
creates, edits and deactivates it, through its partner admins. Traveler Administration
has no write endpoint for rewards (any write on `/admin/rewards` is 403); it sees all
rewards and the removal history. Errors are `application/problem+json`; 409 answers
carry a `code`.

Traveler Administration:

| Request | Answer |
| --- | --- |
| `GET /admin/partners?includeDeactivated=false` | `{"items": [partner]}` sorted by store name, each with its `staff` accounts (`id`, `email`, `role`, `status`) |
| `GET /admin/partners/{id}` | partner, 404 |
| `POST /admin/partners` | Onboards a store with its first partner admin, see below. 201 `{"partner", "setupLink"}` |
| `PUT /admin/partners/{id}` | Edits name, address, location and contact email |
| `PUT /admin/partners/{id}/status` `{"status"}` | `active` or `deactivated`; a deactivated store leaves the locations of its rewards. The login accounts are not touched: use `/admin/staff/{id}/status` |
| `GET /admin/rewards?includeDeactivated=false` | `{"items": [reward]}` sorted by title, each with `partnerId`, `storeName`, `storeStatus` and, once deactivated, `removalReason` and `removedAt` |
| `GET /admin/rewards/{id}` | reward, 404 |
| `GET /admin/reward-removals?partnerId=&rewardId=` | Every deactivated reward (and every location removed by the V8 migration), newest first, with the reason and who removed it (`removedBy` is empty for an automatic removal) |

Onboarding (`POST /admin/partners`) takes the store (`storeName`, `address`,
`location`, optional `contactEmail`) and `newAccount` (`{"email", "name"}`), the first
partner admin. The staff service creates that account (authentik user, group
`traveler-partner-admins`, `staff_users` row with the role `partner_admin`) and the store in
one database transaction; the answer holds the setup link, shown once. If anything fails
after the authentik user was created, the user is deactivated in authentik and no store or
account row is left (its email stays taken in authentik). More `partner` and
`partner_admin` accounts are added with `POST /admin/staff` and a `partnerId`.

Partner and partner admin (the store is always the one of the signed-in account; no
endpoint takes a store id):

| Request | Role | Answer |
| --- | --- | --- |
| `GET /admin/my-store` | both | the store with its staff; 404 `NO_STORE` when the account has none |
| `GET /admin/my-store/rewards` | partner admin | `{"items": [...]}`: the store's rewards, active and deactivated |
| `POST /admin/my-store/rewards` | partner admin | Creates a reward of the store: `title`, `description`, `pointCost`, `voucherValidDays`, optional `availableFrom`/`availableUntil`. 201 with the reward; 409 `STORE_DEACTIVATED` |
| `PUT /admin/my-store/rewards/{rewardId}` | partner admin | Edits it. 404 for a reward of another store (like an unknown one), 409 `REWARD_DEACTIVATED` or `STORE_DEACTIVATED` |
| `POST /admin/my-store/rewards/{rewardId}/removal` `{"reason"}` | partner admin | Deactivates the reward (hidden from the marketplace within a minute; issued vouchers stay valid). The reason needs at least 10 characters after trimming (400 otherwise) and is in the removal history. 404, 409 `REWARD_DEACTIVATED` or `STORE_DEACTIVATED` |
| `POST /admin/my-store/vouchers/redeem` `{"qrToken"}` | both | The voucher scan, see below |
| `GET /admin/my-store/statistics?from=&to=` | both | The statistics of the own store, see below |

Codes: `EMAIL_TAKEN`, `ACCOUNT_DEACTIVATED`, `SELF_CHANGE`, `STORE_DEACTIVATED`,
`REWARD_DEACTIVATED`, `NO_STORE`, `VOUCHER_USED`, `VOUCHER_EXPIRED`, `WRONG_STORE`,
`INVALID_VOUCHER`, `TOURIST_BACKEND_UNAVAILABLE`.

### Rewards owned by stores (V8)

`reward_assignments` keeps one row per reward at its own store (`active` while the reward is
offered, `removed` with the reason once it is deactivated); a partial unique index allows
one active row per reward. The V8 migration moved the data of the old model: the account
of a store (`partners.staff_user_id`) now points at it with `staff_users.partner_id`, every
reward went to the oldest store that offered it (an active store first), any other active
location was removed with the reason "Removed automatically: ..." (nobody as `removed_by`),
a reward that no store offered any more was deactivated, and every reward took a new
version so the tourist backend picks the change up. Rewards without any store stop the
migration (they would have no owner); none exist on the test server.

### Data isolation by store (US-08)

A partner and a partner admin only ever see and change their own store. The store is found from the signed-in
account (`PartnerService.requireStore` / `findStore`, by `staff_users.partner_id`), never from
the request: no `/admin/my-store` endpoint has a store in its path, query or body, and a store
id sent anyway is ignored. `StoreIsolationTest` has two stores, each with a partner and a partner admin, and
checks the store, the rewards (create, change, deactivate), the statistics and the voucher
scan (`WRONG_STORE`); it also reads the mapped `/admin/my-store` endpoints and fails if one
takes a store, partner or shop from the request. A new partner endpoint must use the same
resolver, go into the role table above and into `AdminAccessMatrixTest`.

### Voucher scan

`POST /admin/my-store/vouchers/redeem` takes `{"qrToken": "TRVV1...."}` (at most 512 characters)
and an optional `Idempotency-Key` header (1 to 100 characters). It forwards the token with the
partner's store to the tourist backend (`VouchersApi.redeemVoucher`, which checks the signature,
the store and the dates and marks the voucher as used in one transaction) and answers 200
`{"voucherId", "rewardTitle", "pointsSpent", "issuedAt", "usedAt"}`. The 409 `code` of the
tourist backend is passed on: `VOUCHER_USED` (with `usedAt`), `VOUCHER_EXPIRED` (with
`expiresAt`), `WRONG_STORE`, `INVALID_VOUCHER`. 403 `NO_STORE` when the account has no store
(nothing is called). A deactivated store can still scan the vouchers it issued before (they stay valid until
they expire, AC-50). Everything else that goes wrong with the call (timeout, connection
refused, 5xx, 401, an answer that cannot be read) is 502 `TOURIST_BACKEND_UNAVAILABLE`.

- AC-33 says the scan answers within 2 seconds. The scan has its own client (bean `VouchersApi`
  in `TouristBackendClientConfig`) with a 1.5 s read timeout and a 0.4 s connect timeout
  (`TRAVELER_TOURIST_BACKEND_VOUCHER_READ_TIMEOUT`, `..._VOUCHER_CONNECT_TIMEOUT`); the other
  calls keep the longer timeouts. `TouristVoucherClientTimeoutTest` checks it against a slow
  HTTP server. The service token is fetched at start-up and renewed in the background when 75% of its
  lifetime has passed (`ServiceTokenRenewer`), so a scan normally never waits for authentik; if
  that fails, the token is still fetched on the first call and adds the time of the token call.
- The call carries the `Idempotency-Key` of the caller, or a new one. A 502 can come after the
  voucher was in fact marked as used (the answer was lost): the web app should send the same
  key again, and the tourist backend then returns the first answer. Without a key a second scan
  says `VOUCHER_USED`.
- A used voucher writes one `audit_log` row `voucher.redeem` (entity `voucher`) with
  `voucherId`, `rewardId` and `partnerId`. The token and the key are never stored or logged. A
  failing audit write is logged and does not turn the answer into an error: the voucher is used.
- A deactivated store can still scan: issued vouchers stay valid.

### Statistics of the store

`GET /admin/my-store/statistics?from=YYYY-MM-DD&to=YYYY-MM-DD` reads `stats_reward_daily` for the
own store only. Both days are included and are Europe/Bucharest calendar days. Default: the 30
days up to today; with only `from`, up to today; with only `to`, the 30 days before it. At most
366 days (400 otherwise, also when `from` is after `to`). Answer:
`{"from", "to", "rewards": [{"rewardId", "title", "redemptions", "pointsSpent"}], "days": [{"day", "redemptions"}]}`;
`rewards` has the rewards with redemptions in the range, most redemptions first; `days` has
every day of the range, 0 where there is none. 404 `NO_STORE` without a store. The rows come
from the `redemption` events of the tourist backend (see Event inbox): they count the vouchers
issued for a reward at the store, not the scans.

Versions: every change that the tourist backend can see (the reward, its
deactivation, or the name, address, location or status of the store of a reward)
gives the affected rewards the next value of `reward_version_seq`. The tourist
backend reads them from `/internal/v1/rewards` within a minute (its cache is 60 s);
the answer keeps the same shape, with exactly one entry in `locations` for an offered
reward. Each change writes one `audit_log` row: `partner.create|update|status`,
`reward.create|update|deactivate`, `staff.create|role|status|setup-link`. Vouchers live in the
tourist database and are not touched.

## Resilience and feature flags

NFR-06 and AC-39: when a dependency fails, the part of the admin web app that needs
it is switched off and marked "temporarily unavailable", and the rest keeps working.
Three parts: circuit breakers, a health monitor, and the feature flags. The tourist
backend has the same three for the tourist app, with its own flags and table.

### Circuit breakers

Resilience4j (`resilience4j-spring-boot3`). One breaker per dependency, all with the
same settings in `application.yml` (`resilience4j.circuitbreaker`):

| Breaker | Calls | Timeouts |
| --- | --- | --- |
| `touristBackend` | the generated client: danger flags, voucher redemption, app users, status (a service token that cannot be fetched counts as a failure) | 1 s connect, 5 s read (configurable), token call 2 s |
| `authentik` | the authentik admin API (staff accounts) and its health check | 5 s connect, 5 s read |
| `objectStorage` | photo reads, writes and deletes, and the health check (S3) | 2 s connect, 10 s read, 20 s per call |

- The window is the last 10 calls. From 3 calls on, the breaker opens at 50 %
  failures (connection errors, timeouts, answers 5xx; 4xx does not count) or 80 %
  slow calls (over 3 s).
- **Open** for 30 s: calls fail at once (`CallNotPermittedException`), without a
  connection. Then it turns **half-open** by itself (no call is needed) and lets 2
  trial calls through: both fine closes it, a failing one opens it again.
- What the callers answer while it is open (or the dependency is down):

| Dependency | Answer |
| --- | --- |
| Tourist backend (voucher scan, danger flags, app users) | `502` with code `UPSTREAM_UNAVAILABLE`, at once. The same answer for a timeout or a refused connection (`ResilienceExceptionHandler`) |
| authentik (staff endpoints) | `502` "The identity provider did not answer" |
| Object storage (photos) | `503` "The photo storage is unavailable." |

- Where to see the state: `GET /actuator/health/resilience` shows the state of every
  breaker. An open breaker does not make `/actuator/health` DOWN. The gateway does
  not publish `/actuator`, so this stays internal.

### Feature flags

Table `feature_flags` of the admin database (`key`, `enabled`, `reason`, `updated_at`).
Keys: `scanner` (voucher scan), `danger` (danger flags), `users` (app users),
`staff` (staff accounts), `photos` (attraction photos). A key without a row is on.
`FeatureFlagService` keeps the table in memory for 3 s; if the table cannot be read,
every flag is reported off ("database").

`GET /admin/features` (every staff role: partner, city admin, Traveler Admin) is what the
admin web app reads for its banner. It says nothing sensitive:

```json
{"flags": [{"key": "scanner", "enabled": true, "reason": null}, ... ],
 "updatedAt": "2026-12-20T10:00:05Z"}
```

`reason` is null while the feature is on, `maintenance` when an administrator switched it
off and `unavailable` when a failing dependency did. The stored note and the dependency
name stay out of it. `GET /admin/features/details` (`traveler_admin`) has the full row:
`reason` as stored (`unavailable: <dependency>` or `manual: <note>`) and `manual`. The flags of the tourist app (`checkin`, `routes`, `marketplace`,
`vouchers`, `profile`, `alerts`) are in the tourist database and its `GET /features`.

### Guarded endpoints

`@RequiresFeature(Feature.X)` (same as in the tourist backend) makes an endpoint answer
`503` problem+json with code `FEATURE_UNAVAILABLE`, `feature` (the key) and
`Retry-After: 10` while the flag is off; the handler does not run. The guard runs after
authentication, so 401 and 403 still come first. Flags are read from memory.

| Feature | Guarded | Not guarded, and why |
| --- | --- | --- |
| `scanner` | `POST /admin/my-store/vouchers/redeem` | |
| `danger` | `PUT /admin/attractions/{id}/danger` | |
| `users` | all of `/admin/tourists/**` (the list is read from the tourist backend too) | |
| `staff` | `POST /admin/staff`, `PUT .../role`, `PUT .../status`, `POST .../setup-link` | `GET /admin/staff` and `GET /admin/staff/{id}`: read from the database, names are empty when authentik is down |
| `photos` | `PUT` and `GET /admin/attractions/{id}/photo` | the rest of the attraction endpoints (database only) |

### Health monitor

`HealthMonitor` runs every 5 s (ShedLock `health-monitor`, one instance at a time),
probes the dependencies in parallel, reads the breaker states and writes the flags
(only when they change). The mapping, in `Dependency` and here:

| Dependency down | Watched through | Flags off |
| --- | --- | --- |
| Tourist backend | `GET /internal/v1/status`, `touristBackend` breaker | `scanner`, `danger`, `users` |
| authentik | one user lookup, `authentik` breaker (skipped while not configured) | `staff` |
| Object storage | bucket check, `objectStorage` breaker (skipped while not configured) | `photos` |
| Admin database | the flags cannot be read | all |

A dependency is down when its probe fails or its breaker is open; a half-open breaker
counts as up. A failure is noticed in one run (5 s) and the flag is written in the same
run; recovery takes at most about 30 s plus one run, well inside the minute.

### Switching a flag by hand

A flag whose reason starts with `manual:` is never changed by the monitor, on or off.

- `PUT /admin/features/{key}` with `{"enabled": false, "reason": "partner day"}` (reason
  optional, at most 200 characters) sets it; the stored reason is `manual: partner day`.
- `DELETE /admin/features/{key}` removes the row and hands the flag back to the monitor.
- Unknown key: `404` with code `FEATURE_NOT_FOUND`. Both calls write one `audit_log` row
  (`feature.set`, `feature.release`).

Only the flags of this backend can be changed here. The tourist app's flags are set with
SQL, see the README of the tourist backend.

## Tourist accounts

Code: package `ro.upb.traveler.admin.tourist`. The accounts live in the tourist
backend; these endpoints call its internal API through the generated `AppUsersApi`
(service token included) and keep nothing of the account.

- `GET /admin/tourists?query=&page=&size=`: `{"items": [{"id", "firstName",
  "lastName", "phoneMasked", "status", "createdAt", "lastLoginAt"}], "page", "size",
  "total"}`. `query` is part of the first name, last name or id (at most 100
  characters); `page` counts from 0, `size` is 1 to 100 (default 20). The names
  and the phone are null until the tourist completed the profile. The phone is
  masked by the tourist backend (`+40 7** *** 123`).
- `POST /admin/tourists/{id}/deactivate` and `.../reactivate`: 200 with the item
  after the change. Repeating a call changes nothing. The tourist backend sets the
  status and drops its cached status, so the tourist is refused on the next
  request and at the latest within 1 minute.
- An unknown id answers 404 `TOURIST_NOT_FOUND`. If the tourist backend does not
  answer (down, timeout, refuses the service token) the answer is 502 and nothing
  is audited.
- Audit: one `audit_log` row `tourist.status` (entity `tourist`, the account id,
  `details` = `{"to": "<new status>"}`) for each deactivation or reactivation. No
  name, phone or token is written to the audit log or the logs.

An account that waits for its deletion (the tourist used `DELETE /me`) stays
deactivated when reactivated: the erasure goes on. Revoking the refresh tokens in
authentik is not done; see the tourist backend README, "Refresh tokens after a
deactivation or deletion".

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
authentik cannot be reached the call fails with `ServiceTokenException`. Every call goes
through the `touristBackend` circuit breaker (see Resilience and feature flags).
`TouristBackendClientContractTest` checks every operation against the YAML.

### Danger flags: `PUT /admin/attractions/{id}/danger`

Body `{"dangerFlag", "dangerMessage", "dangerRadiusM"}` (`city_admin`, `traveler_admin`). The message is required
(1 to 500 characters) when flagging and dropped when clearing; the radius is 10 to 2000 and a missing one keeps the
current value; a removed attraction answers 409. `DangerService` saves the flag (new version, audit row
`attraction.danger` with the changed fields) in one transaction, then calls `applyDangerFlag` of the tourist backend
through `AttractionsApi` OUTSIDE the transaction, with `Idempotency-Key: danger-<id>-<version>`. The answer is
`{"attraction": {...}, "propagation": {"status": "immediate"|"pending", "affectedTourists", "pointsAwarded"}}`.
If the tourist backend is down or answers an error the request still succeeds with `pending` and null counts; the
tourist backend then applies the flag from the catalogue within about a minute. Tests: `DangerEndpointTest`.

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
