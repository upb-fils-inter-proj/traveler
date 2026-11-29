# Attraction import tool

`import_attractions.py` loads the attractions from
[`../attractions`](../attractions) into the admin backend through its API, so
nobody has to type them into the admin web app. It can also download the QR code
PDF of every attraction, ready to print.

It reads the Markdown files `attractions/NN-*.md`, converts the photos in
`attractions/images/` to WebP and creates or updates the attractions. It only
reads the content folder; it never changes it.

## Setup

You need Python 3 (3.10 or newer).

```sh
cd content/tools
python3 -m venv venv
venv/bin/pip install -r requirements.txt
```

The `venv/` folder is not committed. Pillow (the image library) is the only
dependency. To run the tests as well, install `requirements-dev.txt` instead.

## Run it

```sh
venv/bin/python import_attractions.py --qr-dir ~/traveler-qr
```

Try it first without sending anything:

```sh
venv/bin/python import_attractions.py --dry-run
```

## Signing in

The tool signs you in once per run, in the browser:

1. It prints an address and opens it in your browser (the authentik sign-in page
   of "Traveler admin"). If the browser does not open, copy the address by hand.
2. You sign in. The tool listens on `http://localhost:5173/auth/callback` for the
   answer, so port 5173 must be free (stop the admin web dev server first).
3. The browser shows "You can close this tab". The tool carries on.

The person signing in must be a staff member with the role `city_admin` or
`traveler_admin`. The tool asks `GET /admin/me` first and stops with a message
if the account is not allowed. The access token stays in memory: it is never
printed or saved.

For scripts, put a token in an environment variable and name it:

```sh
TOKEN=... venv/bin/python import_attractions.py --token-env TOKEN
```

## Flags

| Flag | Meaning |
| --- | --- |
| `--dry-run` | Parse and validate everything and show what would happen. No sign-in, nothing is sent. |
| `--only 01,03` | Only these file numbers. |
| `--replace-photos` | Upload the photo again even if the attraction already has one. |
| `--qr-dir DIR` | Download the QR code PDF of every imported attraction into `DIR`. |
| `--base-url URL` | Admin backend, default `https://traveller-admin.lucasain.dev`. Must be https (http only for localhost). |
| `--issuer URL` | authentik issuer, default `https://traveller-auth.lucasain.dev/application/o/traveler-admin/`. |
| `--token-env VAR` | Read the token from environment variable `VAR` instead of signing in. |
| `--attractions-dir DIR` | Folder with the `NN-*.md` files, default `../attractions`. |

## What is read from a file

| API field | Taken from |
| --- | --- |
| names (RO, EN) | `name.ro`, `name.en` in the front matter |
| descriptions | `## Description (RO)` and `## Description (EN)` |
| location | `coordinates.lat` and `coordinates.lon` |
| history (optional) | `## History (RO)` and `## History (EN)`, if a file has them |
| sources (optional) | the `## Facts` table: one line per fact with its two URLs (same text for RO and EN) |
| pointValue, visitMinutes | `pointValue` and `visitMinutes` in the front matter, if present |

The files do not have `pointValue` or `visitMinutes` today, so the defaults are
used: **pointValue 10, visitMinutes 15**. The tool prints a warning listing those
files. Change the points in the admin web app, or add `pointValue:` to the file.
When an attraction already exists, a value the file lacks is left as it is on the
server, so an edit made in the admin web app is not undone.

Before sending, every file is checked: name 1 to 120 characters, description 1 to
4000, history and sources at most 20000, coordinates in range and inside the
Sinaia/Bucegi area (lat 45.30 to 45.45, lon 25.40 to 25.62), `status` either
`researched` or `approved`. If any file fails, nothing is sent and the problems
are listed.

## Photos

`attractions/images/NN-*.jpg` is matched by number. It is converted to WebP,
scaled down so the longer side is at most 1600 px (small photos are not enlarged),
quality 80, and must stay under 5 MB. It is uploaded when the attraction has no
photo yet, or always with `--replace-photos`. The licence of the photos is in
[`../attractions/images/README.md`](../attractions/images/README.md); the tool
only converts and never edits the originals.

## Running it again

It is safe to run again. The tool lists the attractions on the server and matches
them by **Romanian name** (exact, after trimming spaces). A match is updated (or
left alone when nothing changed), anything else is created. If you rename an
attraction in the file, the tool sees a new attraction: rename it in the admin
web app first. Two attractions with the same Romanian name on the server stop the
run for that attraction.

At the end it prints one line per attraction: created, updated or unchanged;
photo uploaded or skipped; the QR file. The exit code is not 0 if anything
failed; the backend's error message (and the field errors) are printed.

## QR codes

With `--qr-dir DIR` the PDFs are saved as `NN-<slug>-qr-v<version>.pdf`, for
example `01-peles-castle-qr-v1.pdf`. The version is the QR version on the server;
when a code is regenerated, old printed codes stop working, so print the newest
file only.

## Tests

```sh
venv/bin/pip install -r requirements-dev.txt
venv/bin/python -m pytest
```

They cover the parser (against the real files), validation, the WebP conversion,
the matching, the sign-in (with a fake authentik) and a full import, twice,
against a small fake admin API. They never contact the real site.
