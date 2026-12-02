# admin-web

Traveler web app for administrators and staff.

Its backend is [`admin-backend/`](../admin-backend). Staff sign in with
authentik accounts through the Traveler admin OIDC application.

## Stack

Vite, React and TypeScript (strict). Linting with ESLint, tests with Vitest and
Testing Library.

Requires Node `^22.22.2`, `^24.15.0` or `>=26` (the intersection of what the
tools in `package.json` support). CI runs Node 26.

## Sign-in

Staff sign in with their authentik account through the "Traveler admin" OIDC
application, using the authorization code flow with PKCE
([`oidc-client-ts`](https://github.com/authts/oidc-client-ts) with
`react-oidc-context`). There is no client secret.

authentik is not deployed yet, so no value is hard-coded. The app is configured
only through Vite environment variables:

| Variable                             | Meaning                                              |
| ------------------------------------ | ---------------------------------------------------- |
| `VITE_OIDC_AUTHORITY`                | Issuer URL of the authentik application              |
| `VITE_OIDC_CLIENT_ID`                | Client ID of the application                         |
| `VITE_OIDC_REDIRECT_URI`             | Where authentik returns after sign-in, path `/auth/callback` |
| `VITE_OIDC_POST_LOGOUT_REDIRECT_URI` | Where authentik returns after sign-out               |
| `VITE_OIDC_SCOPE`                    | Space-separated scopes, for example `openid profile email` |

Copy [`.env.example`](.env.example) to `.env` and replace the placeholders. Vite
reads the variables at start-up and at build time, so restart the dev server or
rebuild after changing them. The redirect URIs must also be registered in the
authentik application. If a variable is missing or invalid, the app shows a
configuration error that names it instead of failing.

The app has to be served from `localhost` or over HTTPS, because PKCE needs the
browser's Web Crypto API.

Tokens stay in `sessionStorage`, nothing auth-related is written to
`localStorage`. Silent token renewal is not set up yet: when the session
expires, the user signs in again.

## Admin API

The app calls the admin backend on its own origin, with relative URLs under
`/admin/...` and the user's access token in an `Authorization: Bearer` header
(`src/api/`). Errors come back as Spring ProblemDetail: the app shows a
translated summary, the server's `detail`, and each field error from `errors`
next to the matching form field.

In production the web server or gateway that serves the app has to route
`/admin/` to the admin backend. During development `npm run dev` (and
`npm run preview`) forward `/admin/` to `VITE_ADMIN_API_PROXY_TARGET`, which
defaults to `http://localhost:8080`. Set it in `.env` when the backend runs
elsewhere and restart the dev server.

The backend decides who is staff and which role they have. Right after
sign-in the app asks `GET /admin/me` once (`src/auth/RequireStaff.tsx`) and
shares the answer with the whole app (`useStaff`). On a 403, or a role the app
does not know, a full-page "No access" screen replaces the app: no header, no
menu and no section pages, only the signed-in account and a sign-out button.
Any other failure (network, 5xx) shows an error screen with a retry button.

## Sections

After signing in, a header shows the signed-in user with a sign-out button, and
a side menu links to the sections the user's role may use. City Administrator
holds the attraction screens, Partner holds the own store of a partner or partner admin
(its rewards, scanner and statistics), and Traveler Administration holds the staff
accounts, partner stores, the read-only rewards and the removals:

| Section                 | Route                      |
| ----------------------- | -------------------------- |
| City Administrator      | `/city-administrator`      |
| Partner                 | `/partner`                 |
| Traveler Administration | `/traveler-administration` |

| Role             | Sections                                      |
| ---------------- | --------------------------------------------- |
| `city_admin`     | City Administrator                            |
| `partner`        | Partner (store, scan, statistics)             |
| `partner_admin`  | Partner (store, rewards, scan, statistics)    |
| `traveler_admin` | City Administrator and Traveler Administration |

The sections and the roles that may use them are listed in `src/sections.ts`,
which drives both the menu and the routes. Opening a section the role may not
use redirects to the first section it may use. Only `city_admin` and
`traveler_admin` can manage attractions.

## Attractions

In the City Administrator section:

- The list shows the Romanian and English name, status, points and version of
  each attraction, sorted by the backend. A checkbox also shows removed ones.
- The form for a new or existing attraction has the name, description and the
  optional history and sources in Romanian and English side by side, the
  points, the visit duration and the location. The checks match the API
  contract, so most mistakes are shown before anything is sent.
- The location is set on an OpenStreetMap map (Leaflet with `react-leaflet`,
  with the OpenStreetMap attribution) by clicking or dragging the pin, or by
  typing the latitude and longitude. The map starts at Sinaia. Leaflet is only
  downloaded when a form opens.
- A saved attraction can be closed, reopened or removed. Removing asks first
  and is final.
- Photos: any image file is scaled down to at most 1600 pixels on the longer
  side and converted to WebP (quality 0.85) in the browser, then uploaded. The
  current photo is downloaded with the access token and shown from memory.
- "Print QR code" downloads the PDF with the QR code. "Generate new QR code"
  asks first, because the codes already printed stop working.

### Danger flag

Contract: `PUT /admin/attractions/{id}/danger` (`S5_API.md`, US-09).

- The list shows a red "Dangerous" badge on flagged attractions (the warning
  text is its tooltip) and a "Dangerous only" filter (`?dangerousOnly=true`).
- The edit page has a "Safety" panel with the current state. "Flag as
  dangerous" opens a dialog with the warning text (1 to 500 characters, one
  field), the radius (10 to 2000 m, a number input and a slider, starting at
  the current radius or 100 m) and a map preview with a red circle around the
  pin. The result is announced in a live region: how many tourists received the
  points (`immediate`), or that the flag reaches the app within a minute
  (`pending`).
- "Remove flag" asks first and sends `dangerFlag: false`. A 409 means the
  attraction was removed. The edit page map shows the red circle while the
  attraction is flagged. Partners never see it: the attractions section is
  only for `city_admin` and `traveler_admin`.

## Staff accounts

In the Traveler Administration section (Traveler administrators only, the
backend checks the role on every `/admin/staff` call too):

- The list shows email, name, role, status, whether two-factor authentication
  is required, the creation date and the last sign-in. A checkbox also shows
  deactivated accounts (`includeDeactivated=true`).
- "New staff account" asks for email, name (1 to 120 characters) and role. The
  checks match the API contract. The server's field errors are shown next to
  the fields, and an email that is already used (`EMAIL_TAKEN`) is shown on the
  email field. The two partner roles (`partner`, `partner_admin`) also ask for a
  store (a select of the active stores); the other roles have none. The list has
  a Store column.
- After a successful create, and after "New setup link", the one-time setup
  link is shown in the dialog with a Copy button and a warning. The link is
  only kept in the dialog: it is gone when the dialog closes and is never
  stored or logged.
- Per row: change role (between the partner roles the store is kept; a partner
  role from another role needs a store; a role without a store clears it), deactivate or reactivate (each asks first;
  deactivating explains that the person loses access within a minute) and new
  setup link (not for deactivated accounts). Change role and deactivate are
  disabled on your own row (compared by the email from `GET /admin/me`). If
  the server refuses anyway (`SELF_CHANGE`), its message is shown. The row is
  updated from the server's answer.
- The dialogs move the focus inside, keep it there, close with Escape and give
  the focus back to the button that opened them.

## Partner stores, rewards and removals

Traveler Administration has a second-level menu (`/traveler-administration`
staff accounts, `/partners`, `/rewards`, `/removals`). Only `traveler_admin` can
open these pages. Traveler Administration does not create, edit or delete
rewards: only the partner admin of a store does (see "Rewards of the store").

- **Partner stores**: list with a checkbox for deactivated stores and the staff
  accounts of each store with their role. "New partner store" takes the name,
  address, a map location (the same pin picker as the attractions, starting in
  Sinaia), an optional contact email and the first partner admin (email and
  name; the one-time setup link is then shown with the same panel as the staff
  accounts). More partners and partner admins are added on the staff accounts
  page. Stores can be edited, deactivated and reactivated; the dialog says that
  the login accounts are separate.
- **Rewards** (read only): every reward with its store, points, voucher
  validity and status, with a checkbox for deactivated ones (shown with the
  reason). There is no button to create, edit or deactivate.
- **Reward removals**: every deactivated reward with its reason, store, date and
  who removed it, filtered by store and reward. An automatic removal (made by
  the migration to store-owned rewards) is shown as "Automatic".
- Every code of the backend (`ACCOUNT_DEACTIVATED`, `EMAIL_TAKEN`,
  `REWARD_DEACTIVATED`, `STORE_DEACTIVATED`, `NO_STORE`) has a Romanian and English
  message in `ApiErrorMessage`.

## Rewards of the store (partner admin)

In the Partner section the `partner_admin` role has a "Rewards" page
(`/partner/rewards`; a plain partner is sent back to "My store"):

- List of the rewards of the store, active and deactivated (with the reason).
  "New reward" and "Edit" take title, description, point cost, voucher validity
  (default 30 days) and an optional availability window. The store is never sent:
  the backend takes it from the signed-in account.
- "Deactivate" asks for a reason (the button stays disabled below 10 characters
  after trimming) and explains that vouchers already issued stay valid. A
  deactivated reward stays in the list and cannot be changed again.
- A hint says that changes reach the mobile app within a minute. While the store is
  deactivated the buttons are disabled.

## Voucher scanner and store statistics

In the Partner section, for the `partner` and `partner_admin` roles (the same pages for both):

- **Scan voucher** (large button, `/partner/scan`) opens a full-screen page for the partner's device. It asks for the
  rear camera with `getUserMedia` and reads QR codes with the browser's native `BarcodeDetector` where it exists, and
  with [`jsQR`](https://github.com/cozmo/jsQR) 1.4.0 otherwise. jsQR was chosen because it is small, has no
  dependencies, runs in the browser only and is Apache-2.0 licensed; `@zxing/browser` needs `@zxing/library` and is
  several times larger. It is loaded only when the page opens, and `npm audit` reports no vulnerabilities. The camera
  needs HTTPS (or `localhost`). Every camera track is stopped when the page is left.
- If the camera is denied, missing or unsupported, the page explains how to allow it and the code can be typed in
  the text field instead. That field is always shown.
- Only codes starting with `TRVV1.` are sent to `POST /admin/my-store/vouchers/redeem`. Any other code shows "Not a
  Traveler voucher" without a request. The same code seen again within 3 seconds is ignored.
- The answer fills the screen and is announced to screen readers (`role="alert"`, assertive): green "Accepted" with
  the reward and points, red "Already used" with the time, red "Expired" with the date, "Wrong store", "Not a Traveler
  voucher", "No store". "Scan next" goes back to the camera. While waiting the page shows progress, says it is still
  checking after 2 seconds and gives up after 10 seconds. A timeout or a 502 shows "Try again" and nothing is
  changed. Each new code gets a fresh `Idempotency-Key`; "Try again" reuses it, so a retry after a lost answer shows
  the first answer instead of "Already used".
- **My statistics** (`/partner/statistics`) shows redemptions and points per reward in a table and redemptions per
  day as a bar list, for the last 30 days by default. Both dates can be changed (at most 366 days). Only aggregated
  numbers of the partner's own store are shown.

In tests the camera component (`src/partner/QrScanner.tsx`) is replaced by a stub, the same way the map is.

## Statistics and tourist accounts

- **Statistics** (`/city-administrator/statistics`, roles `city_admin` and
  `traveler_admin`): filters for the attraction and a date range (last 30 days
  at first, at most 366), totals, a per-day chart (Recharts, loaded on demand)
  with the same numbers as a table, and a per-attraction table. Traveler
  Administration also gets a Rewards tab with redemptions per reward and store.
  Only aggregated numbers are shown, never names, accounts or positions.
- **Tourist accounts** (`/traveler-administration/tourists`, `traveler_admin`):
  search by name or id, a paged table with the masked phone, and Deactivate or
  Reactivate with a confirmation. A 502 shows that the tourist service did not
  answer, with a retry. The list accepts the count as `total` or `totalItems`.

## Feature flags

When a service fails, the admin backend switches off the feature that needs it
(`scanner`, `danger`, `users`, `staff`, `photos`, see its README). The flag client in
`src/features/` reads `GET /admin/features` (every role may) when the app starts, every
10 s while the page is visible (`document.visibilityState`), when the page becomes
visible again, and at once when any call answers `503` with code `FEATURE_UNAVAILABLE`.
A failed read keeps the last answer.

- A banner above the page names the unavailable features the signed-in role uses
  (a partner is only told about the scanner, a city admin about danger flags and photos).
- The entry points of such a feature are disabled with a short reason: the scan button
  and scanner page (partner), the danger flag buttons, the photo upload, the staff
  account actions (the list stays readable), and the tourist accounts page and menu item.
- When the flag comes back the banner goes and the entry points work again, no reload.
- Before the first answer every feature counts as on. Pages outside the app layout see
  every feature as on.

## Languages

The app is available in Romanian and English (`i18next` with `react-i18next`).
A language switcher is on every screen. The choice is saved in `localStorage`
under `traveler-admin.language`. Without a saved choice the app uses the browser
language when it is Romanian or English, and English otherwise.

The texts live in `src/i18n/locales/ro.json` and `src/i18n/locales/en.json`.
Every key has to exist in both files, a test checks this. Write Romanian with
comma-below diacritics (ș, ț), not cedillas.

## Commands

Run these from `admin-web/`.

| Command             | What it does                                    |
| ------------------- | ----------------------------------------------- |
| `npm ci`            | Install the exact versions from the lock file   |
| `npm run dev`       | Start the dev server on http://localhost:5173   |
| `npm run lint`      | Lint with ESLint                                |
| `npm run typecheck` | Type-check with `tsc`                           |
| `npm test`          | Run the tests (`npm test -- --run` runs once)   |
| `npm run build`     | Type-check and build the app into `dist/`       |
| `npm run preview`   | Serve the built `dist/` locally                 |

## Continuous integration

`.github/workflows/admin-web.yml` runs `npm ci`, lint, typecheck, test and build
on every pull request and on pushes to `main` that touch `admin-web/`.

## Look: theme, fonts, logo

The app follows the Traveler look shared with the mobile app and the authentik
sign-in pages (palette and logo sources in [`../branding/`](../branding)),
based on the Alacrity Education design.

- Colours, radii and fonts are CSS variables at the top of `src/styles.css`
  (`--primary`, `--ink`, `--base-100` ... `--error`, `--radius-field`,
  `--radius-box`). Use the variables in new styles, not hex values. Controls are
  near-square (0.125 rem), cards and dialogs use 1 rem, and there are no shadows.
- Lexend (text) and Lexend Deca (headings) are self-hosted through the
  `@fontsource-variable/lexend` and `@fontsource-variable/lexend-deca` packages
  (SIL Open Font License 1.1), so the app loads no font from a third party.
- The header and the login page show `public/traveler-logo.svg`, the favicon is
  `public/favicon.svg` (the mark). Both are copies of the files in `branding/`.
- Contrast (WCAG AA): ink on the surfaces 14 to 18:1, muted text 6 to 7:1, white
  on the brand violet 11:1 (hover 14:1), white on the error red 6.5:1, links and
  active menu items (violet on the light tint) 9.5:1, success green 5.2:1,
  warning text 4.9:1 on the page background. The accent #6550A3 (6.3:1) is for
  large text and decoration only. Input borders use the muted ink (7:1).
