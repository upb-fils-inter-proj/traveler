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
- `/admin/my-store`: the partner's own store, rewards, voucher scan and statistics (`partner`), see below
- `/internal/v1/...`: the internal API for the tourist backend
  ([`api/internal-api.yaml`](../api/internal-api.yaml)), private network only

## Event inbox and statistics

`POST /internal/v1/events` receives the anonymous events of the outbox of the tourist
backend (P2) in batches of at most 500. It answers `{"accepted": n, "duplicates": m}`.

- Idempotent: the `eventId` of every event is stored in `inbox_events`. In one
  transaction per batch each id is inserted with `on conflict do nothing`; an id that is
  already there is a duplicate and changes nothing. A batch sent twice, or two batches
  sent at the same time, count each event once.
- Statistics: every new `claim` event adds 1 to `claims` in `stats_attraction_daily`
  for the attraction and the Europe/Bucharest day of `occurredAt`. A claim for an
  attraction that does not exist is recorded and logged, but not counted.
- Statistics: every new `redemption` event (`rewardId`, `partnerId`, `points`) adds 1 and its
  points to `stats_reward_daily` for the reward, the store and the Europe/Bucharest day. An
  event for a reward or store that does not exist, or without valid ids and points, is recorded
  and logged, but not counted. The partner statistics read this table.
- Other types (`route_generated`, `route_completed`) are only recorded for now. TODO(P3): the
  hourly aggregation of the spec (route inclusions, a high-water mark) is not built.
- Errors: 400 for an unknown `type`, an empty batch, more than 500 events, a claim
  without `attractionId` and `points`, or a payload with a user identity field
  (`userId`, `email`, `sub`, ...). A rejected batch records nothing.
- Like the rest of the internal API it needs a service token of the tourist backend
  (see Internal API) and is reachable on the private network only.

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
| `/admin/my-store/vouchers/redeem` | own store only | no | no |
| `/admin/my-store/statistics` | own store only | no | no |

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
| `POST /admin/my-store/vouchers/redeem` `{"qrToken"}` | The voucher scan, see below |
| `GET /admin/my-store/statistics?from=&to=` | The statistics of the own store, see below |

Codes: `EMAIL_TAKEN`, `NOT_A_PARTNER`, `ACCOUNT_DEACTIVATED`, `STORE_EXISTS`,
`PARTNER_DEACTIVATED`, `ALREADY_REMOVED`, `STORE_DEACTIVATED`, `NO_STORE`,
`VOUCHER_USED`, `VOUCHER_EXPIRED`, `WRONG_STORE`, `INVALID_VOUCHER`,
`TOURIST_BACKEND_UNAVAILABLE`.

### Data isolation by store (US-08)

A partner only ever sees and changes its own store. The store is found from the signed-in
account (`PartnerService.requireStore` / `findStore`, by `partners.staff_user_id`), never from
the request: no `/admin/my-store` endpoint has a store in its path, query or body, and a store
id sent anyway is ignored. `StoreIsolationTest` has two partners with their own rewards and
statistics and checks the store, the rewards, their removal, the statistics and the voucher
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
(nothing is called). Everything else that goes wrong with the call (timeout, connection
refused, 5xx, 401, an answer that cannot be read) is 502 `TOURIST_BACKEND_UNAVAILABLE`.

- AC-33 says the scan answers within 2 seconds. The scan has its own client (bean `VouchersApi`
  in `TouristBackendClientConfig`) with a 1.5 s read timeout and a 0.4 s connect timeout
  (`TRAVELER_TOURIST_BACKEND_VOUCHER_READ_TIMEOUT`, `..._VOUCHER_CONNECT_TIMEOUT`); the other
  calls keep the longer timeouts. `TouristVoucherClientTimeoutTest` checks it against a slow
  HTTP server. A service token that has to be fetched first adds the time of the token call.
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
