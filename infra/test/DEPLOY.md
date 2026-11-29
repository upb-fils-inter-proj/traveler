# Deploy and roll back

How the test environment at Alacrity Education NGO is deployed, checked and
rolled back. The files are in this folder. The host pulls `main` itself, so it
needs neither a CI runner nor any inbound access.

## One-time setup on the server

1. Install Docker Engine with the Compose plugin, `git` and `openssl`.
2. Create the folder that holds what must not be committed:

   ```bash
   sudo mkdir -p /opt/traveler/certs/tourist /opt/traveler/certs/admin
   sudo chown -R "$USER": /opt/traveler     # the account that deploys
   ```

3. Create `/opt/traveler/.env` from [`.env.example`](.env.example). Replace every
   `change-me` (the comments there say how to generate the authentik values),
   set the two server names, and set `CERTS_DIR=/opt/traveler/certs`.
4. Put `fullchain.pem` and `privkey.pem` for each gateway in
   `/opt/traveler/certs/tourist` and `/opt/traveler/certs/admin`.
5. Open only the two gateway ports to the outside (443 and 8443 by default).
   authentik publishes plain HTTP on `AUTHENTIK_HTTP_PORT` (9000): never open it,
   reach it through the tunnel or an HTTPS proxy. Nothing else is published.
   Behind a tunnel, publish all three on the loopback interface only, see
   "Behind a tunnel" below.
6. Clone the repository to `/opt/traveler/repo`, then install the automatic
   deployment, see below.

## Deploy

**Automatically.** A systemd timer on the host runs `pull-deploy.sh` every 5
minutes (see "Install the automatic deployment"). It fetches `origin/main`, and if
`main` moved and the change touches a backend, the admin web app, the API
contract, `.dockerignore` or this folder, it fast-forwards the checkout and runs
`deploy.sh`.

- A change that touches only something else (documents, workflows) does not
  restart anything.
- If the build fails, the running stack is not touched, and the same commit is not
  tried again until `main` has a newer one.
- While the file `/opt/traveler/paused` exists, nothing is deployed.

**By hand on the server.**

```bash
cd <checkout of the repository>/infra/test
./deploy.sh
```

`deploy.sh` tags the images of both backends with the commit hash, starts the
stack, waits up to 10 minutes for every service to be healthy, and appends the
tag to `/opt/traveler/deployed-tags`. If the backends do not become healthy it
prints the state and the last log lines and fails.

## Install the automatic deployment

On the server, as the account that deploys:

```bash
cd /opt/traveler/repo/infra/test
install -m 755 pull-deploy.sh /opt/traveler/bin/pull-deploy.sh
sed "s/^User=.*/User=$USER/" systemd/traveler-pull-deploy.service \
  | sudo tee /etc/systemd/system/traveler-pull-deploy.service > /dev/null
sudo install -m 644 systemd/traveler-pull-deploy.timer /etc/systemd/system/
sudo systemctl daemon-reload
/opt/traveler/bin/pull-deploy.sh --dry-run      # says what it would do
sudo systemctl enable --now traveler-pull-deploy.timer
```

The script is run from a copy outside the checkout, so a change on `main` never
replaces the program that deploys it. Copy it again when `pull-deploy.sh` changes.

```bash
systemctl list-timers traveler-pull-deploy.timer   # when it runs next
journalctl -u traveler-pull-deploy -n 40           # what it did
sudo systemctl start traveler-pull-deploy.service  # check now, without waiting
sudo systemctl disable --now traveler-pull-deploy.timer   # switch it off
```

### Behind a tunnel

When a tunnel on the same host (for example `cloudflared`) is the only way in,
publish the gateways on the loopback interface. Put this in
`/opt/traveler/repo/infra/test/compose.override.yaml`, which Compose reads
automatically, and keep it out of git (`.git/info/exclude`):

```yaml
services:
  tourist-gateway:
    ports: !override
      - "127.0.0.1:${TOURIST_HTTPS_PORT:-443}:443"
  admin-gateway:
    ports: !override
      - "127.0.0.1:${ADMIN_HTTPS_PORT:-8443}:443"
  authentik-server:
    ports: !override
      - "127.0.0.1:${AUTHENTIK_HTTP_PORT:-9000}:9000"
```

Point the tunnel at `https://localhost:443` and `https://localhost:8443`, with
certificate verification off for a self-signed certificate. Route the authentik
host name to `http://localhost:9000`, for example
`https://traveller-auth.lucasain.dev` → `http://localhost:9000`. The tunnel must
pass on the public host name and `X-Forwarded-Proto: https`: authentik builds
its issuer URLs from them.

### An account that is not in the docker group

Put a small `docker` helper first in the `PATH` of the unit (the unit already
looks in `/opt/traveler/bin` first). It runs docker through `sudo` and passes on
the variable that Compose reads:

```sh
#!/bin/sh
exec sudo -n env "IMAGE_TAG=${IMAGE_TAG:-latest}" /usr/bin/docker "$@"
```

Save it as `/opt/traveler/bin/docker` with mode 755. The account then needs
passwordless `sudo`, so use a dedicated account where that is possible.

## authentik

authentik (`ghcr.io/goauthentik/server:2026.8.5`) runs in the same stack as
`authentik-db`, `authentik-server` and `authentik-worker`. The example host
below is `https://traveller-auth.lucasain.dev`.

**On a server that already runs the stack**, add `PG_PASS`,
`AUTHENTIK_SECRET_KEY`, `AUTHENTIK_BOOTSTRAP_PASSWORD` and
`AUTHENTIK_BOOTSTRAP_EMAIL` to `/opt/traveler/.env`, and the `authentik-server`
lines to `compose.override.yaml`, before this reaches `main`. Otherwise the
deployment stops with `Set ... in .env`.

**First login.** Open `https://traveller-auth.lucasain.dev/` and sign in as
`akadmin` with `AUTHENTIK_BOOTSTRAP_PASSWORD`. The bootstrap values are read on
the very first start only, so change the password in authentik afterwards.

**Upgrades.** Change the tag of both authentik services together, after reading
the release notes. authentik does not support downgrading, so back up its
database first (see "Roll back").

### Sign-in applications

The blueprint [`authentik/blueprints/traveler.yaml`](authentik/blueprints/traveler.yaml)
creates the two applications and the two service clients. The worker applies it by itself when it starts
and whenever the file changes. Changes made to these two applications in the
authentik interface are overwritten the next time it is applied.

| Application | Slug = client ID | Redirect URIs |
| --- | --- | --- |
| Traveler admin (staff) | `traveler-admin` | `http://localhost:5173/auth/callback`, `<ADMIN_WEB_URL>/auth/callback` |
| Traveler app (tourists) | `traveler-app` | `TRAVELER_APP_REDIRECT_URI`, a placeholder until the mobile app work (EN-05) sets it |

- Issuer: `https://<authentik host>/application/o/<slug>/`, for example
  `https://traveller-auth.lucasain.dev/application/o/traveler-admin/`. Its
  `.well-known/openid-configuration` lists every endpoint.
- Public clients (no secret), authorization code flow with PKCE. Access tokens
  last 15 minutes, refresh tokens 30 days; authentik issues a refresh token
  only when the client asks for the `offline_access` scope.
- `aud` is the client ID, so each backend accepts only its own application's
  tokens.
- The tourist backend checks the issuer `${AUTHENTIK_PUBLIC_URL}/application/o/traveler-app/`
  and reads the signing keys from `authentik-server` over the `authentik-edge`
  network. Set `AUTHENTIK_PUBLIC_URL` (public address of authentik, without a
  trailing slash) in `/opt/traveler/.env`; the deployment stops without it.
- `sub` is the authentik user's UUID (`sub_mode: user_uuid`) instead of the
  default hashed ID, because the admin backend maps (`iss`, `sub`) to a row in
  `staff_users`, and those rows are seeded by hand on the test environment. The
  user's page in the admin interface does not show the UUID: while signed in
  as an administrator, open
  `https://traveller-auth.lucasain.dev/api/v3/core/users/?username=<username>`
  and read `uuid`.

The admin web app (`admin-web/.env`) uses the "Traveler admin" application:

| Variable | Value |
| --- | --- |
| `VITE_OIDC_AUTHORITY` | `https://traveller-auth.lucasain.dev/application/o/traveler-admin/` |
| `VITE_OIDC_CLIENT_ID` | `traveler-admin` |
| `VITE_OIDC_REDIRECT_URI` | `http://localhost:5173/auth/callback`, or `<ADMIN_WEB_URL>/auth/callback` |
| `VITE_OIDC_POST_LOGOUT_REDIRECT_URI` | `http://localhost:5173/login`, or `<ADMIN_WEB_URL>/login` |
| `VITE_OIDC_SCOPE` | `openid profile email` |

`ADMIN_WEB_URL` and `TRAVELER_APP_REDIRECT_URI` are read when the blueprint is
applied. After changing them in `/opt/traveler/.env` and deploying, the file
itself has not changed, so apply it by hand:

```bash
docker compose --env-file /opt/traveler/.env exec authentik-worker \
  ak apply_blueprint custom/traveler.yaml
```

### Service clients (calls between the backends)

The same blueprint creates two confidential OAuth2 providers with the
`client_credentials` grant, one per direction. Their secrets come from
`TOURIST_BACKEND_CLIENT_SECRET` and `ADMIN_BACKEND_CLIENT_SECRET` in `.env`
(`.env.example` has the generation command). A secret is read when the
blueprint is applied, so after changing one, apply it by hand as shown above.

| Client ID (and slug) | Caller | Receiver and endpoints (spec section 7) |
| --- | --- | --- |
| `traveler-tourist-backend` | tourist backend | admin backend: `GET /internal/attractions`, `GET /internal/rewards`, `POST /internal/events` |
| `traveler-admin-backend` | admin backend | tourist backend: `POST /internal/attractions/{id}/danger`, `POST /internal/vouchers/redeem`, `POST /internal/app-users/{id}/deactivate` |

The second client is needed because the specification has the admin backend
call the tourist backend (danger flags, voucher redemption, account
deactivation).

**How a backend gets a token.** In authentik 2026.8 a confidential provider
accepts the plain client ID and secret (authentik runs the call as a service
account it creates, `ak-<provider name>-client_credentials`; no app password is
needed):

```bash
curl -s https://<authentik host>/application/o/token/ \
  -d grant_type=client_credentials \
  -d client_id=traveler-tourist-backend \
  --data-urlencode "client_secret=$TOURIST_BACKEND_CLIENT_SECRET"
```

The answer has `access_token` (a JWT, valid 5 minutes, no refresh token) and
`expires_in`. The caller sends it as `Authorization: Bearer ...` and asks for a
new one shortly before it expires. Source:
<https://docs.goauthentik.io/add-secure-apps/providers/oauth2/client_credentials>.

**What the receiving backend checks.** `aud` of a token is the client ID of the
provider that issued it, so the receiver identifies its caller by the issuer
and the audience. Both must match, and the signature must verify against the
issuer's keys:

| Receiver | Issuer | JWKS URL | Audience |
| --- | --- | --- | --- |
| admin backend, `/internal/**` | `http://authentik-server:9000/application/o/traveler-tourist-backend/` | `<issuer>jwks/` | `traveler-tourist-backend` |
| tourist backend, `/internal/**` | `http://authentik-server:9000/application/o/traveler-admin-backend/` | `<issuer>jwks/` | `traveler-admin-backend` |

The token endpoint of every provider is
`<AUTHENTIK_PUBLIC_URL>/application/o/token/`. These tokens differ from user
tokens in issuer and audience, so a user token (`traveler-app`,
`traveler-admin`) is not accepted on `/internal/**`, and a service token is not
accepted on the public APIs. The `sub` is the service account's hashed ID and
carries no meaning.

**How each backend uses them.** Both backends do both jobs: they get a token
for their own calls, and they check the token of the caller on `/internal/**`.
`compose.yaml` sets the variables below; both backends are on the
`authentik-edge` network, which is how they reach `authentik-server:9000`.

| Variable | Admin backend | Tourist backend |
| --- | --- | --- |
| `TRAVELER_SERVICE_CLIENT_CLIENT_ID` | `traveler-admin-backend` | `traveler-tourist-backend` |
| `TRAVELER_SERVICE_CLIENT_CLIENT_SECRET` | `ADMIN_BACKEND_CLIENT_SECRET` | `TOURIST_BACKEND_CLIENT_SECRET` |
| `TRAVELER_SERVICE_CLIENT_TOKEN_URI` | `http://authentik-server:9000/application/o/token/` | same |
| `TRAVELER_INTERNAL_AUTH_ISSUER` | `http://authentik-server:9000/application/o/traveler-tourist-backend/` | `http://authentik-server:9000/application/o/traveler-admin-backend/` |
| `TRAVELER_INTERNAL_AUTH_JWK_SET_URI` | `http://authentik-server:9000/application/o/traveler-tourist-backend/jwks/` | `http://authentik-server:9000/application/o/traveler-admin-backend/jwks/` |
| `TRAVELER_INTERNAL_AUTH_AUDIENCE` | default `traveler-tourist-backend` | default `traveler-admin-backend` |

- Outgoing: the backend asks the token endpoint for a token (client
  credentials, 2 second timeouts), keeps it until 30 seconds before it expires
  and sends it as `Authorization: Bearer` with every call to the other backend.
  When the other backend answers 401 it gets a new token and tries once more.
  If authentik cannot be reached, the call fails; the tourist backend then
  serves its cached attractions and rewards as before.
- Incoming: `/internal/**` has its own filter chain with its own decoder.
  Without a valid service token of the right client it answers 401. A user
  token is refused there, and a service token is refused on the user APIs.
  The gateways still answer 404 for `/internal/`.
- `TRAVELER_INTERNAL_AUTH_PERMIT_ALL=true` switches the incoming check off for
  local development. It is off by default and `compose.yaml` never sets it.
- The issuer must be exactly the `iss` of the tokens. authentik builds it from
  the host name of the request, and the backends ask for tokens at
  `authentik-server:9000`, so service tokens carry the internal address, for
  example `http://authentik-server:9000/application/o/traveler-admin-backend/`
  (checked on the test environment). User tokens are requested through the
  public address and carry `AUTHENTIK_PUBLIC_URL`. A wrong issuer shows up as
  401 between the backends.

### Test users (test environment only)

`authentik/blueprints/test-users.yaml` creates one authentik user per role,
with emails under `@test.traveller.invalid`:

| Username | Role | Signs in to |
| --- | --- | --- |
| `traveler-test-tourist` | tourist | Traveler app |
| `traveler-test-partner` | partner | Traveler admin |
| `traveler-test-city-admin` | city_admin | Traveler admin |
| `traveler-test-traveler-admin` | traveler_admin | Traveler admin |

The passwords come from `TEST_TOURIST_PASSWORD`, `TEST_PARTNER_PASSWORD`,
`TEST_CITY_ADMIN_PASSWORD` and `TEST_TRAVELER_ADMIN_PASSWORD` in `.env`. The
blueprint sets them each time it is applied, so a changed value takes effect
after `ak apply_blueprint custom/test-users.yaml`. Sign in with the username on
the standard authentik login page; the applications use authentik's default
authentication flow, so a local user can sign in. Tourists use these accounts
until Google sign-in (EN-04.2) is set up. **Do not deploy this file to
production:** delete it from the blueprints folder and remove the `TEST_*_PASSWORD`
lines from `compose.yaml` there.

authentik only authenticates. The roles of the three staff users live in the
admin database, and the tourist's account is created by the tourist backend on
first sign-in. Run on the Docker host, in `infra/test`, after the admin backend
has started once (it creates `staff_users`):

```bash
./seed-staff.sh                               # the three staff test users
./seed-staff.sh <authentik-username> <role>   # a real person: partner, city_admin or traveler_admin
```

The script reads the user's UUID and email from authentik's database and
upserts the `staff_users` row (matched by email) with
`oidc_issuer = <AUTHENTIK_PUBLIC_URL>/application/o/traveler-admin/` and
`oidc_subject = <UUID>`, status `active`. Set `AUTHENTIK_PUBLIC_URL` in `.env`
to the exact public URL authentik uses in token issuers, with no trailing
slash. It can be run again at any time. If Docker needs sudo or another env
file, set `COMPOSE`, for example
`COMPOSE="sudo docker compose --env-file /opt/traveler/.env" ./seed-staff.sh`.
Only the test partner gets a placeholder row in `partners` (a partner is tied
to a store by `partners.staff_user_id`). Partner stores of real people are
created by Traveler Administration in the admin web app, so
`./seed-staff.sh <username> partner` seeds the staff role only.

## Admin web app, photos and QR codes

The admin gateway image contains the admin web app (`admin-web/Dockerfile`), so
the app and the admin API share one address. Its sign-in settings come from
`AUTHENTIK_PUBLIC_URL` and `ADMIN_WEB_URL` when the image is built.

Add to `/opt/traveler/.env` (see `.env.example` for how to generate each value):

- `AUTHENTIK_PUBLIC_URL`, for example `https://traveller-auth.lucasain.dev`.
- `TRAVELER_QR_PRIVATE_KEY`, the Ed25519 key that signs the attractions' QR codes.
  Keep it: a new key makes every printed code invalid.
- `TRAVELER_QR_PUBLIC_KEY`, its public key for the tourist backend (derivation in `.env.example`).
- `TRAVELER_VOUCHER_SIGNING_KEY`, the Ed25519 key that signs the QR codes of vouchers, for the
  tourist backend only (generation in `.env.example`). Keep it: a new key changes every voucher's code.
- Push notifications: the compose file sets `TRAVELER_PUSH_PROVIDER=log` for the tourist backend, so a danger alert
  writes one log line per device (user id and the masked token) and sends nothing. To switch to Firebase later:
  create a Firebase project, download a service account key, add its JSON on ONE line to `/opt/traveler/.env` as
  `TRAVELER_PUSH_FCM_SERVICE_ACCOUNT_JSON`, set `TRAVELER_PUSH_PROVIDER=fcm` (in `.env`; compose reads it) and
  redeploy. With `fcm` and no key the tourist backend does not start; an unknown provider does not start either.
- `OBJECT_STORAGE_ACCESS_KEY` and `OBJECT_STORAGE_SECRET_KEY` for RustFS. The
  admin backend creates the bucket (`OBJECT_STORAGE_BUCKET`, default `traveler`).

Only staff listed in the admin database can use the admin web app. Until staff
accounts can be managed in the app, give a person a staff role with
`./seed-staff.sh <authentik-username> <role>` (see "Test users" above).

## Data exports and account deletion (US-10)

The tourist backend writes the personal data exports of tourists to the same
object storage as the photos: bucket `OBJECT_STORAGE_BUCKET`, key
`exports/{userId}/{exportId}.json`, with the same `OBJECT_STORAGE_ACCESS_KEY` and
`OBJECT_STORAGE_SECRET_KEY` (RustFS root key, so it can write). There is nothing
more to set up, but:

- The bucket must exist: the admin backend creates it when it starts, so start it
  at least once before tourists request exports.
- Exports are kept for 7 days (`TRAVELER_ACCOUNT_EXPORT_RETENTION`, default
  `7d`); an hourly job deletes expired files and rows. If the storage is down,
  exports fail and are retried 3 times, and the download answers 503.
- Account deletion: `DELETE /me` deactivates the account at once, and a daily job
  (03:30 UTC) deletes it after `TRAVELER_ACCOUNT_DELETION_GRACE_PERIOD` (default
  `7d`, must be less than 30 days) with all its rows, and deletes its export
  files first. The files of a deleted account must not stay in the bucket: if
  the storage is down, the account is kept and the job retries the next day.
- Database backups still hold the data of a deleted account. Keep them no longer
  than 30 days, so that the data is gone within 30 days (AC-43).
- The tourist backend's migration V7 adds the columns for this; it runs when the
  backend starts, like the others.

The test environment's bucket is not public: files are only reachable through the
tourist backend, which streams a file to its owner after checking the token.

## Check a deployment

```bash
cd infra/test
docker compose --env-file /opt/traveler/.env ps
```

Both backends, `authentik-server` and `authentik-worker` must show `healthy`.
Through the public gateways, the OpenAPI description must answer (use `-k` only
with a self-signed certificate), and authentik must answer its health check:

```bash
curl -k https://<tourist-server-name>/v3/api-docs
curl -k https://<admin-server-name>:8443/v3/api-docs
curl -i https://traveller-auth.lucasain.dev/-/health/ready/
```

`/actuator/` and `/internal/` answer 404 from outside, on purpose.

## Roll back

1. Pause the automatic deployment, otherwise the timer deploys `main` again
   within minutes and undoes the rollback:

   ```bash
   touch /opt/traveler/paused
   ```

2. Find the tag to go back to. The last line of `/opt/traveler/deployed-tags` is
   the running version, the one before it is the previous version:

   ```bash
   tail -n 3 /opt/traveler/deployed-tags
   ```

3. Deploy that tag:

   ```bash
   ./deploy.sh <tag>
   ```

   The images of earlier deployments stay on the server, so this starts them
   without a build. If the images were removed, the
   script builds them again from the checked-out commit, so check out that commit
   first.

4. When `main` has the fix, remove `/opt/traveler/paused`.

### The databases are not rolled back

Flyway migrations only go forward. A rollback changes the application, not the
database. It works when the new version added tables or columns that the old
version ignores. It can fail at start-up when the new version changed or removed
something the old version needs.

When a migration is the problem, fix forward: correct it in a new migration and
deploy that. Never edit a migration that has already run. The test data is not
precious, so as a last resort the volumes can be removed and recreated:

```bash
docker compose --env-file /opt/traveler/.env down --volumes
./deploy.sh
```

This deletes all three databases, including every authentik account.

authentik's own migrations only go forward too, and authentik does not support
downgrading. A rollback to a commit with an older authentik image needs its
database restored from a backup taken before the upgrade:

```bash
docker compose --env-file /opt/traveler/.env exec -T authentik-db \
  pg_dump -U authentik authentik > authentik-$(date +%F).sql
```

## Everyday commands

```bash
docker compose --env-file /opt/traveler/.env logs -f tourist-backend
docker compose --env-file /opt/traveler/.env restart admin-backend
docker compose --env-file /opt/traveler/.env down      # stops, keeps the data
```
