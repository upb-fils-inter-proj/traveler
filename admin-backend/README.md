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
- `/internal/v1/...`: the internal API for the tourist backend
  ([`api/internal-api.yaml`](../api/internal-api.yaml)), private network only

## Who may use what

The rules are one table in `SecurityConfig`. A path under `/admin` that no rule
names is denied to everybody, and `AdminAccessMatrixTest` fails for any mapped
endpoint that has no decision in its table.

| Path | partner | city_admin | traveler_admin |
| --- | --- | --- | --- |
| `/admin/me` | yes | yes | yes |
| `/admin/attractions/**` | no | yes | yes |
| `/admin/staff/**` | no | no | yes |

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
