# Deploy and roll back

How the test environment at Alacrity Education NGO is deployed, checked and
rolled back. The files are in this folder. The host pulls `main` itself, so it
needs neither a CI runner nor any inbound access.

## One-time setup on the server

1. Install Docker Engine with the Compose plugin, `git` and `openssl`.
2. Create the folder that holds what must not be committed:

   ```bash
   sudo mkdir -p /opt/traveler/certs/edge /opt/traveler/certs/tourist /opt/traveler/certs/admin
   sudo chown -R "$USER": /opt/traveler     # the account that deploys
   ```

3. Create `/opt/traveler/.env` from [`.env.example`](.env.example). Replace every
   `change-me` (the comments there say how to generate the authentik values),
   set the three server names, and set `CERTS_DIR=/opt/traveler/certs`.
4. Put `fullchain.pem` and `privkey.pem` for the edge proxy and each gateway in
   `/opt/traveler/certs/edge`, `/opt/traveler/certs/tourist` and
   `/opt/traveler/certs/admin`. Behind a tunnel, self-signed ones are enough.
5. Only the edge proxy publishes a port (`EDGE_HTTPS_PORT`, 443 by default); it
   sends each host name to the tourist gateway, the admin gateway or authentik.
   Open only that port to the outside. Behind a tunnel, publish it on the
   loopback interface only, see "Behind a tunnel" below.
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
publish the edge proxy on the loopback interface. Put this in
`/opt/traveler/repo/infra/test/compose.override.yaml`, which Compose reads
automatically, and keep it out of git (`.git/info/exclude`):

```yaml
services:
  edge:
    ports: !override
      - "127.0.0.1:${EDGE_HTTPS_PORT:-443}:443"
```

Point every public host name of the tunnel at the same service,
`https://localhost:443`, with certificate verification off (No TLS Verify) for
a self-signed certificate. For example `traveller.lucasain.dev`,
`traveller-admin.lucasain.dev` and `traveller-auth.lucasain.dev` all go to
`https://localhost:443`; the edge proxy tells them apart by host name. The
tunnel must pass on the public host name (the default: leave "HTTP Host Header"
empty). The edge proxy trusts the client address in `X-Forwarded-For` only from
the loopback interface and Docker's networks, and tells authentik and the
gateways that the request came over HTTPS.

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

### Branding (Traveler look of the sign-in pages)

The blueprint [`authentik/blueprints/branding.yaml`](authentik/blueprints/branding.yaml)
sets the default brand: title `Traveler`, the Traveler logo and favicon, a calm
`#FBFBFD` background with a faint grid, and the Alacrity palette (violet
`#3F3170`, ink `#16141F`, near-square corners) as the brand's custom CSS. It also
gives `default-authentication-flow`, the sign-in flow of tourists and staff, the
title "Welcome to Traveler" and the same background. The worker applies it by
itself, like the other blueprints, and the brand and the flow are set only in
the attributes named in the file.

The logo files are not uploaded to authentik. `compose.yaml` mounts three files
of [`branding/`](../../branding) read-only into `authentik-server`, under
`/web/dist/assets/images/`, which authentik serves as
`/static/dist/assets/images/<file>` without a signed link:

| File in `branding/` | URL on the authentik host | Used as |
| --- | --- | --- |
| `traveler-logo.svg` | `/static/dist/assets/images/traveler-logo.svg` | brand logo |
| `traveler-mark.svg` | `/static/dist/assets/images/traveler-mark.svg` | favicon |
| `traveler-flow-background.svg` | `/static/dist/assets/images/traveler-flow-background.svg` | flow background |

To change the logo, change the file in `branding/` and restart `authentik-server`
(the mount is read at start). To change colours or the title, edit
`branding.yaml`. Changes made to the default brand in the authentik interface
are overwritten the next time the blueprint is applied. Files uploaded in
authentik (Customization, Files) would be served with a link that expires, which
is why the static path is used. Check after a deploy:
`curl -sI https://<authentik host>/static/dist/assets/images/traveler-logo.svg`
answers `200` with `content-type: image/svg+xml`.

### Google sign-in

Tourists sign in to the Traveler app with their Google account. Nothing is
created in advance: authentik makes a user the first time a Google account signs
in. The blueprint [`authentik/blueprints/google-source.yaml`](authentik/blueprints/google-source.yaml)
defines the Google source, its two flows and the sign-in page of the Traveler app;
`traveler.yaml` applies it first. It is a normal authorization code flow, and
authentik sends a PKCE challenge (S256) to Google too.

**Google Cloud Console** (https://console.cloud.google.com, a project of the team):

1. *APIs & Services > OAuth consent screen*: user type External, app name and
   support email, and the scopes `openid`, `email` and `profile` (none sensitive).
   In *Testing* mode only the listed test users can sign in (add every tester);
   to let everybody in, publish the app (*Publish app*). Verification is not
   needed for these three scopes.
2. *APIs & Services > Credentials > Create credentials > OAuth client ID*, type
   **Web application**.
   - Authorized JavaScript origin: the authentik base URL, for example
     `https://traveller-auth.lucasain.dev` (no trailing slash).
   - Authorized redirect URI: `<authentik base URL>/source/oauth/callback/google/`,
     for example `https://traveller-auth.lucasain.dev/source/oauth/callback/google/`.
     The source slug is `google` and must not change, or the URI changes with it.
3. Copy the client ID and the client secret.

**Settings.** Put them in `/opt/traveler/.env` before this reaches `main`, because
compose stops with `Set TRAVELER_GOOGLE_CLIENT_ID in .env` otherwise:

| Variable | Value |
| --- | --- |
| `TRAVELER_GOOGLE_CLIENT_ID` | the client ID (`...apps.googleusercontent.com`) |
| `TRAVELER_GOOGLE_CLIENT_SECRET` | the client secret |

Both go to `authentik-server` and `authentik-worker`; the worker applies the
blueprint. After changing them, apply it by hand (the file did not change):

```bash
docker compose --env-file /opt/traveler/.env exec authentik-worker \
  ak apply_blueprint custom/google-source.yaml
```

**What a Google tourist gets.** A new authentik user with the username
`google-<Google user ID>`, the name and email from Google, type *external*, path
`users/traveler-tourists`, no group and **no password** (the password hash stays empty, so no
password can ever match; a tourist never creates one). The user is found again by Google's user ID, so changing the email at
Google changes nothing here.

**Matching mode.** The source uses *identifier* matching: only Google's own
user ID links a Google login to an authentik user. It never matches by email or
username. Otherwise anyone who can get a Google account with a staff member's
email address (or an unverified one) would sign in as that staff member, the
administrators included. A Google user whose email equals a staff email gets a
separate user, with no staff group and no `staff_users` row. Do not change the
mode to `email_link` or `username_link`.

**Where the Google button appears.** The Traveler app provider has its own
sign-in flow, `traveler-app-authentication` (identification with the Google
button, password, an optional second factor, login). The Traveler admin provider
does not have one, so it keeps the brand's default flow, which shows no Google
button: staff sign in with the password and, for administrators, the second
factor, exactly as before. To check it, open
`https://<authentik host>/api/v3/flows/executor/traveler-app-authentication/` (lists
`Google` under `sources`) and `.../default-authentication-flow/` (no sources).

**A Google tourist cannot use the admin web app.** The admin backend accepts a
token only if its `iss` and `sub` match an active row of `staff_users`
(`StaffAuthenticationFilter`); any other token has no role and every `/admin`
request answers 403. Google users have no such row, and the admin web app only
creates rows through staff management.

**Production: Google only.** The password field of the Traveler app sign-in is
there for the test tourist (`traveler-test-tourist`). In production, delete
`test-users.yaml` and, in `google-source.yaml`, remove the `traveler-app-password`
stage binding (order 20) and set `user_fields: []` on `traveler-app-identification`,
so the page shows only the Google button. The Traveler app sign-in then has no
password at all.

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
  serves its cached attractions and rewards as before. The last copy of them is
  in Redis, which keeps it on the `redis-data` volume (append-only file, flushed
  every second), so it survives a Redis restart during an admin outage.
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
| `traveler-test-partner` | partner (Test store) | Traveler admin |
| `traveler-test-partner-admin` | partner_admin (Test store) | Traveler admin |
| `traveler-test-city-admin` | city_admin | Traveler admin |
| `traveler-test-traveler-admin` | traveler_admin | Traveler admin |

The four staff test users live in the authentik path `users/traveler-staff`, so staff
management in the admin application can manage them (role, deactivation, setup
link); the test tourist lives in `users/traveler-test` and cannot be managed there.
After this changed, apply the blueprint again on an existing server
(`ak apply_blueprint custom/test-users.yaml`) so the path of the users is updated.

The passwords come from `TEST_TOURIST_PASSWORD`, `TEST_PARTNER_PASSWORD`,
`TEST_PARTNER_ADMIN_PASSWORD`, `TEST_CITY_ADMIN_PASSWORD` and
`TEST_TRAVELER_ADMIN_PASSWORD` in `.env` (`compose.yaml` passes them to the
authentik worker; the new `TEST_PARTNER_ADMIN_PASSWORD` must be in `.env` before
the stack is updated, or compose refuses to start). The
blueprint sets them each time it is applied, so a changed value takes effect
after `ak apply_blueprint custom/test-users.yaml`. Sign in with the username on
the authentik login page (staff on the default flow, the test tourist on the sign-in
page of the Traveler app, see "Google sign-in"). The test city admin, traveler admin and partner admin must set up an
authenticator app at their first Traveler admin sign-in (see "Staff accounts
and two-factor authentication"). The test tourist keeps its password so that
the mobile app can be tried without a Google account; real tourists sign in with
Google only (see "Google sign-in"). **Do not deploy this file to
production:** delete it from the blueprints folder and remove the `TEST_*_PASSWORD`
lines from `compose.yaml` there.

authentik only authenticates. The roles of the four staff users live in the
admin database, and the tourist's account is created by the tourist backend on
first sign-in. Run on the Docker host, in `infra/test`, after the admin backend
has started once (it creates `staff_users`):

```bash
./seed-staff.sh                               # the four staff test users
./seed-staff.sh <authentik-username> <role>   # a real person: partner, partner_admin, city_admin or traveler_admin
```

The script reads the user's UUID and email from authentik's database and
upserts the `staff_users` row (matched by email) with
`oidc_issuer = <AUTHENTIK_PUBLIC_URL>/application/o/traveler-admin/` and
`oidc_subject = <UUID>`, status `active`. Set `AUTHENTIK_PUBLIC_URL` in `.env`
to the exact public URL authentik uses in token issuers, with no trailing
slash. It can be run again at any time. If Docker needs sudo or another env
file, set `COMPOSE`, for example
`COMPOSE="sudo docker compose --env-file /opt/traveler/.env" ./seed-staff.sh`.
The test partner and the test partner admin are two accounts of the same
placeholder store "Test store" (a store has many staff accounts: each partner or
partner admin row in `staff_users` points at its store with `partner_id`). The
script creates the store once. Partner stores of real people are created by
Traveler Administration in the admin web app together with their first partner
admin, so `./seed-staff.sh <username> partner` or `partner_admin` seeds the
staff role only (the account has no store until Traveler Administration gives
it one on the staff accounts page).

**Roles of a store.** A *partner admin* creates, edits and deactivates the
rewards of the store, scans vouchers and sees the store's statistics. A
*partner* scans vouchers and sees the statistics. Traveler Administration does
not create or edit rewards: it sees all rewards (read only) and the removal
history. The admin database migration `V8` that introduced this gives each
existing reward to one store (the oldest active store that offered it) and
removes the other locations of the reward with an automatic reason in the
removal history; a store that had one partner account keeps it with the role
`partner`, so its first partner admin has to be created (or the existing account
promoted) by Traveler Administration.

### Staff accounts and two-factor authentication

[`authentik/blueprints/traveler-staff.yaml`](authentik/blueprints/traveler-staff.yaml)
holds everything the admin backend's staff-account endpoints (US-13) need. The
worker applies it by itself, like `traveler.yaml`; `traveler.yaml` and
`test-users.yaml` ask authentik to apply it first.

**Groups.** `traveler-administrators` (City Administrators and Traveler
Administration), `traveler-partner-admins` (partner admins of a store) and
`traveler-partners` (partners). The admin backend puts each staff user in
exactly one of them according to the role it keeps in the admin database. The
names can be changed with `TRAVELER_AUTHENTIK_ADMIN_GROUP`,
`TRAVELER_AUTHENTIK_PARTNER_ADMIN_GROUP` and `TRAVELER_AUTHENTIK_PARTNER_GROUP`
of the admin backend, but the blueprint and its policies use the default names.
The groups carry no permissions in authentik. The test users are members
(`test-users.yaml`): the city admin and the traveler admin of
`traveler-administrators`, the partner admin of `traveler-partner-admins`, the
partner of `traveler-partners`. `seed-staff.sh` does not touch groups.

**Who is asked for a second factor.** Only members of `traveler-administrators`
and `traveler-partner-admins`, and only when signing in to Traveler admin.
Plain partners, tourists and the Traveler app are not asked.

- *First sign-in without a device.* After the password, authentik shows a QR
  code for an authenticator app (TOTP, 6 digits, 30 seconds). The person scans
  it and enters the first code, which finishes the sign-in. The stage
  `traveler-admin-login-mfa` has `not_configured_action: configure`.
- *Every later sign-in.* authentik asks for the code of the device (TOTP or a
  WebAuthn key, if the person added one in their authentik settings) at sign-in,
  and once more when the admin web app asks for a token. A code works only once,
  so the second prompt needs the next code from the app: the person waits up to
  30 seconds. This is deliberate. authentik can skip a repeated prompt only
  through a "remember this browser" cookie, which would also let a session
  without a second factor through.

**Why it is built this way.** authentik sessions are shared between
applications. Someone who signed in to the Traveler app (or to authentik
itself) with a password only already has a session when the admin web app asks
for a token, so a check placed in the *authentication* flow would not run. The
second factor is therefore in the **authorization flow** of the Traveler admin
provider (`traveler-admin-authorization`), which authentik runs on every
authorization request, whichever flow created the session. Its validation stage
is bound to the groups `traveler-administrators` and `traveler-partner-admins`
with two policy bindings (either group is enough); for anyone else the stage is skipped (the flow is otherwise empty, which is the
implicit consent of the default flow). `last_auth_threshold` is `seconds=0`, so
the stage always asks. An
application policy on the authentication method was not used: it can only
allow or deny, it could not enrol a new device, and it would need the same
flow anyway.

**Limits to know.**

- Refresh tokens do not go through the flow again: the second factor is proved
  when the token is first issued, and a refresh token lasts 30 days. Disabling
  an account in authentik stops refreshing, and the admin backend checks the
  account status on every request.
- Closed gap, for the record: the default authentication flow asks no second
  factor from a person who has no device, so someone who knew only an
  administrator's password could sign in there, enrol their own device in the
  authentik user settings and pass the check above with it. To prevent this,
  `traveler-staff.yaml` adds the stage `traveler-admin-login-mfa` to
  `default-authentication-flow` (order 35, after the password and the default
  flow's own validation stage, before the login stage). A policy
  (`traveler-administrator-without-device`: member of `traveler-administrators`
  or `traveler-partner-admins`, and no authenticator) makes it apply only to administrators without a device,
  who must enrol one before they get a session. Administrators who have a device
  are asked for it by the default flow's own stage (order 30). The stage is added
  by slug; the managed default blueprint is not replaced. Plain partners and
  tourists are not affected. What remains: an administrator with no device yet is enrolled
  at the first sign-in, so the person who first uses the setup link must be that
  administrator.

**Lost device.** An administrator who lost the device cannot get a Traveler
admin token. Open the user in authentik (Directory > Users > the user > MFA
Devices) as `akadmin`, delete the TOTP device, and send a new setup link if the
password is lost as well (see below). At the next Traveler admin sign-in the
person enrols a new device. The service account of the admin backend cannot
delete devices.

### Setup links (recovery flow)

The flow `traveler-staff-setup` (designation recovery) is the recovery flow of
the default brand. A link created by the API opens it with the user already
identified: the person chooses a password (12 characters at least, repeated)
and the flow ends. An administrator or partner admin enrols the second factor at the next Traveler
admin sign-in. The link works once (a second use shows the form but
the password is refused) and expires after the duration given in the request.

The admin backend creates a link with:

```
POST <authentik>/api/v3/core/users/{user pk}/recovery/
Authorization: Bearer <AUTHENTIK_ADMIN_API_TOKEN>
Content-Type: application/json

{"token_duration": "days=1"}          (the admin backend sends this; the body can be left out)
```

The answer is `{"link": "<url>"}`. `{user pk}` is the integer `pk` of the
authentik user (the `uuid` is not accepted). Without `token_duration` the default of the
authentik system settings applies. The format is `days=1`, `hours=12`.
The link is built from the host of the request, so the admin backend should call
authentik through its public URL, or replace the host with
`TRAVELER_AUTHENTIK_PUBLIC_URL`, before showing it to a person.

### Service account of the admin backend

`traveler-staff.yaml` creates the user `traveler-admin-backend-api` (type
service account) and an API token with the identifier
`traveler-admin-backend-api-token`, intent `api`, no expiry. The key of the
token is the value of `AUTHENTIK_ADMIN_API_TOKEN`. Generate it with
`openssl rand -hex 32` and set it in `/opt/traveler/.env` **before the deploy**:
the worker refuses to start without it. The admin backend sends it as
`Authorization: Bearer <token>` (`TRAVELER_AUTHENTIK_API_TOKEN`). Like the
other secrets read by blueprints, a new value takes effect after
`ak apply_blueprint custom/traveler-staff.yaml`.

The user has the RBAC role `traveler-admin-backend-api`:

| Permission | Scope | Used for |
| --- | --- | --- |
| `authentik_core.view_user` | all users | `GET /api/v3/core/users/` (`?username=`, `?email=`) |
| `authentik_core.add_user` | all users | `POST /api/v3/core/users/` |
| `authentik_core.change_user` | all users | `PATCH /api/v3/core/users/{pk}/` (name, email, `is_active`: deactivate or reactivate) |
| `authentik_core.reset_user_password` | all users | `POST /api/v3/core/users/{pk}/recovery/` |
| `authentik_core.delete_user` | all users | `DELETE /api/v3/core/users/{pk}/`: only the erasure of a tourist's identity (see "Data exports and account deletion") |
| `authentik_core.view_group` | only the three staff groups | `GET /api/v3/core/groups/?name=traveler-administrators` (the group's uuid) |
| `authentik_core.add_user_to_group` | only the two staff groups | `POST /api/v3/core/groups/{uuid}/add_user/` with `{"pk": <user pk>}` |
| `authentik_core.remove_user_from_group` | only the two staff groups | `POST /api/v3/core/groups/{uuid}/remove_user/` with `{"pk": <user pk>}` |

It cannot create or change groups, flows, providers, applications or tokens,
or see other groups. A staff user is created with
`{"username": <email>, "name": ..., "email": ..., "is_active": true, "path": "users/traveler-staff"}`;
moving between groups is a `remove_user` and an `add_user`. Staff accounts are
deactivated, never deleted. Only a tourist's identity is deleted, and only
through `DELETE /internal/v1/identities/{subject}`, which refuses superusers,
service accounts, users in `users/traveler-staff` and members of the two staff
groups (tourists have no authentik path of their own).

**Residual risk.** authentik cannot limit a permission on users to the staff
users: `change_user`, `reset_user_password` and `delete_user` apply to every user, including
`akadmin`. Whoever holds the token can reset an authentik administrator's
password or delete any user, `akadmin` included. Keep the token only in the admin backend's environment, and never log
it.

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
- The same job deletes the tourist's sign-in identity (name, email, login) in
  authentik, because the tourist backend has no authentik token: it calls the
  admin backend (`DELETE /internal/v1/identities/{subject}`, service token of
  the tourist backend), whose service account needs `authentik_core.delete_user`.
  **Apply `traveler-staff.yaml` before deploying this version**
  (`ak apply_blueprint custom/traveler-staff.yaml`), or the deletion is refused
  by authentik and retried every day. The subject of an erased account is kept
  alone in `pending_identity_deletions` until authentik confirms; if the admin
  backend or authentik is down the job retries at every run, and logs a warning
  when a subject has waited more than 3 days
  (`TRAVELER_ACCOUNT_IDENTITY_DELETION_WARN_AFTER`). Look at that table and at
  the warnings: the data must be gone within 30 days.
- Database backups still hold the data of a deleted account. Keep them no longer
  than 30 days, so that the data is gone within 30 days (AC-43).
- The tourist backend's migration V7 adds the columns for this; it runs when the
  backend starts, like the others.

The test environment's bucket is not public: files are only reachable through the
tourist backend, which streams a file to its owner after checking the token.

## SMS (Twilio Verify)

By default (`TRAVELER_SMS_PROVIDER=log`) no SMS is sent: the verification code is
written to the tourist backend log. For real SMS use Twilio Verify:

1. In the Twilio console create a Verify service (Verify > Services > Create).
   Its SID starts with `VA`. Twilio creates and checks the codes itself.
2. Create an API key (Account > API keys & tokens > Create API key, type
   Standard). The key SID starts with `SK`; the secret is shown only once.
3. Put the four values in `.env`:
   `TRAVELER_TWILIO_ACCOUNT_SID` (`AC...`, on the Account Dashboard),
   `TRAVELER_TWILIO_API_KEY_SID`, `TRAVELER_TWILIO_API_KEY_SECRET` and
   `TRAVELER_TWILIO_VERIFY_SERVICE_SID`.
4. Set `TRAVELER_SMS_PROVIDER=twilio` and redeploy. The tourist backend does not
   start when one value is empty or has the wrong prefix; the error names the
   variable.

A trial Twilio account only sends to verified caller IDs (add the test phones in
Phone Numbers > Verified Caller IDs). Twilio bills each successful verification
plus the SMS. If Twilio is down or slow, the profile endpoints answer 503
`FEATURE_UNAVAILABLE`.

## Check a deployment

```bash
cd infra/test
docker compose --env-file /opt/traveler/.env ps
```

Both backends, `authentik-server` and `authentik-worker` must show `healthy`.
Through the edge proxy, the OpenAPI description must answer (use `-k` only
with a self-signed certificate), and authentik must answer its health check:

```bash
curl -k https://<tourist-server-name>/v3/api-docs
curl -k https://<admin-server-name>/v3/api-docs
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

This deletes all three databases, including every authentik account, and the
Redis data (the cache fills up again by itself).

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
