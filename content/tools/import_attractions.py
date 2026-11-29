#!/usr/bin/env python3
"""Load the Traveler attractions from content/attractions into the admin backend.

Reads the Markdown files, converts the photos to WebP and creates or updates the
attractions through the admin API. Safe to run again: attractions are matched by
their Romanian name, so nothing is created twice. See README.md in this folder.
"""

from __future__ import annotations

import argparse
import base64
import dataclasses
import hashlib
import http.server
import io
import json
import os
import re
import secrets
import sys
import threading
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request
import webbrowser
from pathlib import Path
from typing import Callable

DEFAULT_BASE_URL = "https://traveller-admin.lucasain.dev"
DEFAULT_ISSUER = "https://traveller-auth.lucasain.dev/application/o/traveler-admin/"
CLIENT_ID = "traveler-admin"
SCOPES = "openid profile email offline_access"
CALLBACK_PORT = 5173
CALLBACK_PATH = "/auth/callback"

DEFAULT_POINT_VALUE = 10
DEFAULT_VISIT_MINUTES = 15

NAME_MAX = 120
DESCRIPTION_MAX = 4000
LONG_TEXT_MAX = 20000
PHOTO_MAX_BYTES = 5 * 1024 * 1024
PHOTO_MAX_SIDE = 1600
PHOTO_QUALITY = 80
# Sanity box around Sinaia and the Bucegi mountains.
LAT_RANGE = (45.30, 45.45)
LON_RANGE = (25.40, 25.62)
ALLOWED_ROLES = ("city_admin", "traveler_admin")
VALID_STATUSES = ("researched", "approved")

DEFAULT_ATTRACTIONS_DIR = Path(__file__).resolve().parent.parent / "attractions"


class ToolError(Exception):
    """A problem the person running the tool can read and act on."""


# --------------------------------------------------------------------------
# Markdown parser
# --------------------------------------------------------------------------


@dataclasses.dataclass
class Attraction:
    number: str  # "01"
    slug: str  # "peles-castle"
    path: Path
    name_ro: str = ""
    name_en: str = ""
    description_ro: str = ""
    description_en: str = ""
    history_ro: str | None = None
    history_en: str | None = None
    sources: str | None = None
    lat: float | None = None
    lon: float | None = None
    point_value: int | None = None  # None: the file has no value
    visit_minutes: int | None = None
    status: str = ""
    problems: list[str] = dataclasses.field(default_factory=list)

    @property
    def label(self) -> str:
        return f"{self.number}-{self.slug}"


FILE_RE = re.compile(r"^(\d{2})-([a-z0-9]+(?:-[a-z0-9]+)*)\.md$")


def _scalar(raw: str) -> str:
    raw = raw.strip()
    if raw and raw[0] in "\"'":
        quote = raw[0]
        end = raw.find(quote, 1)
        if end > 0:
            return raw[1:end]
    return re.sub(r"\s+#.*$", "", raw).strip()


def parse_front_matter(text: str) -> tuple[dict, str]:
    """Split a file into its front matter (a small YAML subset) and its body.

    Supports `key: value` lines and one or two levels of nesting by indentation,
    which is all the attraction files use.
    """
    lines = text.splitlines()
    if not lines or lines[0].strip() != "---":
        raise ToolError("the file does not start with a '---' front matter block")
    end = next((i for i in range(1, len(lines)) if lines[i].strip() == "---"), None)
    if end is None:
        raise ToolError("the front matter block is not closed with '---'")
    root: dict = {}
    stack: list[tuple[int, dict]] = [(-1, root)]
    for number, line in enumerate(lines[1:end], start=2):
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        indent = len(line) - len(line.lstrip(" "))
        match = re.match(r"^([A-Za-z_][\w-]*)\s*:(.*)$", line.strip())
        if not match:
            raise ToolError(f"front matter line {number} is not 'key: value': {line.strip()!r}")
        while stack and indent <= stack[-1][0]:
            stack.pop()
        key, rest = match.group(1), match.group(2)
        if _scalar(rest) == "" and not rest.strip().startswith(("'", '"')):
            child: dict = {}
            stack[-1][1][key] = child
            stack.append((indent, child))
        else:
            stack[-1][1][key] = _scalar(rest)
    return root, "\n".join(lines[end + 1 :])


def split_sections(body: str) -> dict[str, str]:
    """Return the text under each `## Heading`, keyed by the heading."""
    sections: dict[str, list[str]] = {}
    current: str | None = None
    for line in body.splitlines():
        heading = re.match(r"^##\s+(.+?)\s*$", line)
        if heading:
            current = heading.group(1)
            sections[current] = []
        elif current is not None:
            sections[current].append(line)
    return {name: "\n".join(lines).strip() for name, lines in sections.items()}


URL_RE = re.compile(r"<(https?://[^>\s]+)>|(https?://[^\s|<>]+)")


def sources_from_facts(facts: str) -> str | None:
    """Turn the `## Facts` table into plain text: one line per fact with its URLs."""
    lines = []
    read_on = re.search(r"Sources read on (\d{4}-\d{2}-\d{2})", facts)
    for row in facts.splitlines():
        row = row.strip()
        if not row.startswith("|"):
            continue
        cells = [c.strip() for c in row.strip("|").split("|")]
        if len(cells) < 2 or cells[0].lower() == "fact" or set(cells[0]) <= set("-: "):
            continue
        urls = [m.group(1) or m.group(2) for cell in cells[1:] for m in URL_RE.finditer(cell)]
        lines.append(f"{cells[0]}: {' ; '.join(urls)}" if urls else cells[0])
    if not lines:
        return None
    header = f"Sources read on {read_on.group(1)}." if read_on else "Sources."
    return header + "\n" + "\n".join(lines)


def _number(raw, what: str, problems: list[str], integer: bool = False):
    if raw is None or raw == "":
        return None
    try:
        return int(raw) if integer else float(raw)
    except (TypeError, ValueError):
        problems.append(f"{what} is not a {'whole number' if integer else 'number'}: {raw!r}")
        return None


def parse_attraction(path: Path) -> Attraction:
    """Parse one `NN-slug.md` file. Problems are collected in `.problems`."""
    match = FILE_RE.match(path.name)
    if not match:
        raise ToolError(f"{path.name}: the file name must look like NN-slug.md")
    item = Attraction(number=match.group(1), slug=match.group(2), path=path)
    try:
        meta, body = parse_front_matter(path.read_text(encoding="utf-8"))
    except ToolError as exc:
        item.problems.append(str(exc))
        return item
    sections = split_sections(body)
    name = meta.get("name") if isinstance(meta.get("name"), dict) else {}
    coords = meta.get("coordinates") if isinstance(meta.get("coordinates"), dict) else {}
    item.name_ro = (name.get("ro") or "").strip()
    item.name_en = (name.get("en") or "").strip()
    item.status = str(meta.get("status") or "")
    item.lat = _number(coords.get("lat"), "coordinates.lat", item.problems)
    item.lon = _number(coords.get("lon"), "coordinates.lon", item.problems)
    point = meta.get("pointValue", meta.get("point_value"))
    minutes = meta.get("visitMinutes", meta.get("visit_minutes"))
    item.point_value = _number(point, "pointValue", item.problems, integer=True)
    item.visit_minutes = _number(minutes, "visitMinutes", item.problems, integer=True)
    item.description_ro = sections.get("Description (RO)", "")
    item.description_en = sections.get("Description (EN)", "")
    item.history_ro = sections.get("History (RO)") or None
    item.history_en = sections.get("History (EN)") or None
    item.sources = sources_from_facts(sections.get("Facts", ""))
    if str(meta.get("order", "")) != "" and meta.get("order") != str(int(item.number)):
        item.problems.append(f"front matter order {meta.get('order')!r} does not match file number {item.number}")
    if meta.get("id") and meta.get("id") != item.slug:
        item.problems.append(f"front matter id {meta.get('id')!r} does not match file name slug {item.slug!r}")
    return item


# --------------------------------------------------------------------------
# Validation
# --------------------------------------------------------------------------


def validate(item: Attraction) -> list[str]:
    """Check an attraction against the API limits. Returns all problems found."""
    problems = list(item.problems)
    if item.status not in VALID_STATUSES:
        problems.append(f"status is {item.status!r}; only {', '.join(VALID_STATUSES)} files are imported")
    for label, value in (("name (RO)", item.name_ro), ("name (EN)", item.name_en)):
        if not 1 <= len(value.strip()) <= NAME_MAX:
            problems.append(f"{label} must be 1..{NAME_MAX} characters, has {len(value.strip())}")
    for label, value in (("description (RO)", item.description_ro), ("description (EN)", item.description_en)):
        if not 1 <= len(value) <= DESCRIPTION_MAX:
            problems.append(f"{label} must be 1..{DESCRIPTION_MAX} characters, has {len(value)}")
    for label, value in (
        ("history (RO)", item.history_ro),
        ("history (EN)", item.history_en),
        ("sources", item.sources),
    ):
        if value is not None and len(value) > LONG_TEXT_MAX:
            problems.append(f"{label} must be at most {LONG_TEXT_MAX} characters, has {len(value)}")
    if item.lat is None or item.lon is None:
        if not any("coordinates" in p for p in problems):
            problems.append("coordinates.lat and coordinates.lon are required")
    else:
        if not -90 <= item.lat <= 90:
            problems.append(f"lat {item.lat} is outside -90..90")
        if not -180 <= item.lon <= 180:
            problems.append(f"lon {item.lon} is outside -180..180")
        if not LAT_RANGE[0] <= item.lat <= LAT_RANGE[1] or not LON_RANGE[0] <= item.lon <= LON_RANGE[1]:
            problems.append(
                f"coordinates {item.lat}, {item.lon} are outside the Sinaia/Bucegi area "
                f"(lat {LAT_RANGE[0]}..{LAT_RANGE[1]}, lon {LON_RANGE[0]}..{LON_RANGE[1]})"
            )
    for label, value in (("pointValue", item.point_value), ("visitMinutes", item.visit_minutes)):
        if value is not None and value <= 0:
            problems.append(f"{label} must be greater than 0, is {value}")
    return problems


def norm_name(name: str) -> str:
    return unicodedata.normalize("NFC", name).strip()


def check_unique_names(items: list[Attraction]) -> dict[str, list[str]]:
    """Two files with the same Romanian name would collide when matching."""
    seen: dict[str, str] = {}
    problems: dict[str, list[str]] = {}
    for item in items:
        key = norm_name(item.name_ro)
        if not key:
            continue
        if key in seen:
            problems.setdefault(item.label, []).append(f"same Romanian name as {seen[key]}")
        else:
            seen[key] = item.label
    return problems


def load_attractions(directory: Path, only: list[str] | None = None) -> list[Attraction]:
    if not directory.is_dir():
        raise ToolError(f"attractions folder not found: {directory}")
    files = sorted(p for p in directory.glob("[0-9][0-9]-*.md") if p.is_file())
    items = [parse_attraction(p) for p in files]
    if only:
        wanted = {o.strip().zfill(2) for o in only if o.strip()}
        known = {i.number for i in items}
        missing = sorted(wanted - known)
        if missing:
            raise ToolError(f"--only: no attraction file for {', '.join(missing)}")
        items = [i for i in items if i.number in wanted]
    if not items:
        raise ToolError(f"no NN-*.md files found in {directory}")
    return items


def defaulted_fields(item: Attraction) -> list[str]:
    out = []
    if item.point_value is None:
        out.append(f"pointValue={DEFAULT_POINT_VALUE}")
    if item.visit_minutes is None:
        out.append(f"visitMinutes={DEFAULT_VISIT_MINUTES}")
    return out


# --------------------------------------------------------------------------
# Photos
# --------------------------------------------------------------------------


def find_photo(directory: Path, number: str) -> Path | None:
    matches = sorted(
        p for p in (directory / "images").glob(f"{number}-*") if p.suffix.lower() in (".jpg", ".jpeg", ".png")
    )
    return matches[0] if matches else None


def convert_to_webp(source: Path) -> bytes:
    """Scale so the longer side is at most 1600 px (never up) and save as WebP, quality 80."""
    from PIL import Image, ImageOps

    with Image.open(source) as img:
        img = ImageOps.exif_transpose(img)
        img = img.convert("RGBA" if "A" in img.getbands() else "RGB")
        img.thumbnail((PHOTO_MAX_SIDE, PHOTO_MAX_SIDE), Image.LANCZOS)
        quality = PHOTO_QUALITY
        while True:
            buf = io.BytesIO()
            img.save(buf, format="WEBP", quality=quality, method=4)
            data = buf.getvalue()
            if len(data) < PHOTO_MAX_BYTES:
                return data
            if quality <= 40:
                raise ToolError(f"{source.name}: still {len(data)} bytes at quality {quality}; the limit is 5 MB")
            quality -= 10


def is_webp(data: bytes) -> bool:
    return len(data) >= 12 and data[:4] == b"RIFF" and data[8:12] == b"WEBP"


# --------------------------------------------------------------------------
# Admin API client
# --------------------------------------------------------------------------


class ApiError(Exception):
    def __init__(self, status: int, message: str):
        super().__init__(message)
        self.status = status


def problem_text(status: int, body: bytes) -> str:
    """Readable text from a ProblemDetail body: detail and the field errors."""
    try:
        data = json.loads(body.decode("utf-8"))
        if not isinstance(data, dict):
            raise ValueError
    except (ValueError, UnicodeDecodeError):
        snippet = body[:200].decode("utf-8", "replace").strip()
        return f"HTTP {status}" + (f": {snippet}" if snippet else "")
    parts = [f"HTTP {status}"]
    detail = data.get("detail") or data.get("title")
    if detail:
        parts.append(str(detail))
    for err in data.get("errors") or []:
        if isinstance(err, dict):
            parts.append(f"{err.get('field', '?')}: {err.get('message', '')}")
    return ": ".join(parts[:2]) + "".join(f" [{p}]" for p in parts[2:])


class AdminClient:
    def __init__(self, base_url: str, token: str, timeout: float = 60.0):
        self.base_url = base_url.rstrip("/")
        self._token = token  # kept in memory only, never printed
        self.timeout = timeout

    def _request(self, method: str, path: str, body: bytes | None = None, content_type: str | None = None):
        headers = {"Authorization": f"Bearer {self._token}", "Accept": "application/json"}
        if content_type:
            headers["Content-Type"] = content_type
        req = urllib.request.Request(self.base_url + path, data=body, method=method, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                return resp.status, resp.read(), resp.headers
        except urllib.error.HTTPError as exc:
            raise ApiError(exc.code, problem_text(exc.code, exc.read())) from None
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            reason = getattr(exc, "reason", exc)
            raise ApiError(0, f"cannot reach {self.base_url}: {reason}") from None

    def _json(self, method: str, path: str, payload: dict | None = None):
        body = json.dumps(payload).encode("utf-8") if payload is not None else None
        _, data, _ = self._request(method, path, body, "application/json" if body else None)
        return json.loads(data.decode("utf-8"))

    def me(self) -> dict:
        return self._json("GET", "/admin/me")

    def list_attractions(self) -> list[dict]:
        return self._json("GET", "/admin/attractions?includeRemoved=false")["items"]

    def create(self, payload: dict) -> dict:
        return self._json("POST", "/admin/attractions", payload)

    def update(self, attraction_id: str, payload: dict) -> dict:
        return self._json("PUT", f"/admin/attractions/{attraction_id}", payload)

    def upload_photo(self, attraction_id: str, webp: bytes) -> dict:
        _, data, _ = self._request("PUT", f"/admin/attractions/{attraction_id}/photo", webp, "image/webp")
        return json.loads(data.decode("utf-8"))

    def qr_pdf(self, attraction_id: str) -> bytes:
        _, data, _ = self._request("GET", f"/admin/attractions/{attraction_id}/qr-code.pdf")
        return data


def check_base_url(url: str) -> None:
    """A bearer token must not travel over plain http to another machine."""
    parsed = urllib.parse.urlparse(url)
    if parsed.scheme == "https":
        return
    if parsed.scheme == "http" and parsed.hostname in ("localhost", "127.0.0.1", "::1"):
        return
    raise ToolError(f"--base-url must be https (http is allowed only for localhost): {url}")


# --------------------------------------------------------------------------
# Matching and payloads
# --------------------------------------------------------------------------


def match_existing(item: Attraction, existing: list[dict]) -> dict | None:
    """Find the server attraction with the same Romanian name (exact, after trimming)."""
    key = norm_name(item.name_ro)
    found = [e for e in existing if norm_name(((e.get("translations") or {}).get("ro") or {}).get("name") or "") == key]
    if len(found) > 1:
        raise ToolError(f"{len(found)} attractions on the server are named {item.name_ro!r}; fix this by hand first")
    return found[0] if found else None


def build_payload(item: Attraction, existing: dict | None = None) -> dict:
    """The AttractionInput body.

    On an update, fields the file does not have (pointValue, visitMinutes, history)
    keep the value on the server, so an edit made in the admin web app is not reset.
    """
    ex_tr = (existing or {}).get("translations") or {}

    def kept(lang: str, field: str):
        return (ex_tr.get(lang) or {}).get(field)

    point = item.point_value
    minutes = item.visit_minutes
    if existing:
        point = point if point is not None else existing.get("pointValue")
        minutes = minutes if minutes is not None else existing.get("visitMinutes")
    return {
        "location": {"lat": item.lat, "lon": item.lon},
        "pointValue": point if point is not None else DEFAULT_POINT_VALUE,
        "visitMinutes": minutes if minutes is not None else DEFAULT_VISIT_MINUTES,
        "translations": {
            "ro": {
                "name": norm_name(item.name_ro),
                "description": item.description_ro,
                "history": item.history_ro if item.history_ro is not None else kept("ro", "history"),
                "sources": item.sources if item.sources is not None else kept("ro", "sources"),
            },
            "en": {
                "name": norm_name(item.name_en),
                "description": item.description_en,
                "history": item.history_en if item.history_en is not None else kept("en", "history"),
                "sources": item.sources if item.sources is not None else kept("en", "sources"),
            },
        },
    }


def is_unchanged(payload: dict, existing: dict) -> bool:
    loc = existing.get("location") or {}
    want = payload["location"]
    if abs(float(loc.get("lat", 1e9)) - want["lat"]) > 1e-6 or abs(float(loc.get("lon", 1e9)) - want["lon"]) > 1e-6:
        return False
    if existing.get("pointValue") != payload["pointValue"] or existing.get("visitMinutes") != payload["visitMinutes"]:
        return False
    for lang in ("ro", "en"):
        have = (existing.get("translations") or {}).get(lang) or {}
        for field, value in payload["translations"][lang].items():
            if (have.get(field) or None) != (value or None):
                return False
    return True


# --------------------------------------------------------------------------
# Sign-in (authorization code + PKCE)
# --------------------------------------------------------------------------


def _http_json(url: str, data: bytes | None = None, timeout: float = 30.0) -> dict:
    headers = {"Accept": "application/json"}
    if data is not None:
        headers["Content-Type"] = "application/x-www-form-urlencoded"
    req = urllib.request.Request(url, data=data, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        raw = exc.read()
        try:
            err = json.loads(raw.decode("utf-8"))
            text = f"{err.get('error', '')} {err.get('error_description', '')}".strip()
        except (ValueError, UnicodeDecodeError):
            text = ""
        raise ToolError(f"sign-in server answered HTTP {exc.code} for {urllib.parse.urlparse(url).path}: {text}") from None
    except (urllib.error.URLError, TimeoutError, OSError, ValueError) as exc:
        raise ToolError(f"cannot reach the sign-in server at {url}: {getattr(exc, 'reason', exc)}") from None


def pkce_pair() -> tuple[str, str]:
    verifier = secrets.token_urlsafe(64)
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode("ascii")).digest()).rstrip(b"=").decode()
    return verifier, challenge


def discover(issuer: str) -> tuple[str, str]:
    url = issuer.rstrip("/") + "/.well-known/openid-configuration"
    doc = _http_json(url)
    try:
        return doc["authorization_endpoint"], doc["token_endpoint"]
    except KeyError as exc:
        raise ToolError(f"the discovery document at {url} has no {exc.args[0]}") from None


class _CallbackHandler(http.server.BaseHTTPRequestHandler):
    result: dict | None = None

    def do_GET(self):  # noqa: N802
        parsed = urllib.parse.urlparse(self.path)
        if parsed.path != CALLBACK_PATH:
            self.send_error(404)
            return
        params = {k: v[0] for k, v in urllib.parse.parse_qs(parsed.query).items()}
        self.server.result = params  # type: ignore[attr-defined]
        ok = "code" in params and "error" not in params
        page = (
            "<!doctype html><meta charset=utf-8><title>Traveler import</title>"
            + ("<p>Signed in. You can close this tab.</p>" if ok else "<p>Sign-in failed. You can close this tab.</p>")
        ).encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(page)))
        self.end_headers()
        self.wfile.write(page)

    def log_message(self, *args):
        pass


def interactive_login(
    issuer: str,
    open_browser: Callable[[str], object] = webbrowser.open,
    port: int = CALLBACK_PORT,
    timeout: float = 300.0,
    out=None,
) -> str:
    """Sign in once in the browser and return an access token (memory only)."""
    out = out or sys.stderr
    auth_endpoint, token_endpoint = discover(issuer)
    redirect_uri = f"http://localhost:{port}{CALLBACK_PATH}"
    verifier, challenge = pkce_pair()
    state = secrets.token_urlsafe(24)
    query = urllib.parse.urlencode(
        {
            "response_type": "code",
            "client_id": CLIENT_ID,
            "redirect_uri": redirect_uri,
            "scope": SCOPES,
            "state": state,
            "code_challenge": challenge,
            "code_challenge_method": "S256",
        }
    )
    url = auth_endpoint + ("&" if "?" in auth_endpoint else "?") + query
    try:
        server = http.server.HTTPServer(("127.0.0.1", port), _CallbackHandler)
    except OSError as exc:
        raise ToolError(f"cannot listen on 127.0.0.1:{port} for the sign-in answer: {exc}") from None
    server.result = None  # type: ignore[attr-defined]
    server.timeout = 1.0
    print("Open this address to sign in (the browser should open by itself):", file=out)
    print(url, file=out, flush=True)
    try:
        # Run the browser opening off the main thread so a blocking launcher cannot stall the server.
        threading.Thread(target=open_browser, args=(url,), daemon=True).start()
        deadline = time.monotonic() + timeout
        while server.result is None and time.monotonic() < deadline:  # type: ignore[attr-defined]
            server.handle_request()
    finally:
        server.server_close()
    params = server.result  # type: ignore[attr-defined]
    if params is None:
        raise ToolError("timed out waiting for the sign-in to finish")
    if "error" in params:
        raise ToolError(f"sign-in refused: {params['error']} {params.get('error_description', '')}".strip())
    if not secrets.compare_digest(params.get("state", ""), state):
        raise ToolError("sign-in answer has the wrong state value; try again")
    if not params.get("code"):
        raise ToolError("sign-in answer has no code")
    form = urllib.parse.urlencode(
        {
            "grant_type": "authorization_code",
            "code": params["code"],
            "redirect_uri": redirect_uri,
            "client_id": CLIENT_ID,
            "code_verifier": verifier,
        }
    ).encode()
    token = _http_json(token_endpoint, data=form).get("access_token")
    if not token:
        raise ToolError("the token endpoint answered without an access_token")
    return token


# --------------------------------------------------------------------------
# The run
# --------------------------------------------------------------------------


@dataclasses.dataclass
class Row:
    label: str
    name: str
    result: str = "-"
    photo: str = "-"
    qr: str = "-"
    failed: bool = False


def print_table(rows: list[Row], headers: tuple[str, ...], getters, out=None) -> None:
    out = out or sys.stdout
    data = [[g(r) for g in getters] for r in rows]
    widths = [max(len(h), *(len(line[i]) for line in data)) if data else len(h) for i, h in enumerate(headers)]
    fmt = "  ".join(f"{{:<{w}}}" for w in widths)
    print(fmt.format(*headers), file=out)
    print(fmt.format(*("-" * w for w in widths)), file=out)
    for line in data:
        print(fmt.format(*line), file=out)


def run_dry(items: list[Attraction], directory: Path, qr_dir: Path | None, out=None) -> int:
    out = out or sys.stdout
    print("Dry run: nothing is sent and no sign-in happens.\n", file=out)
    rows = []
    failures = 0
    for item in items:
        photo = find_photo(directory, item.number)
        if photo is None:
            photo_text = "none found"
        else:
            try:
                photo_text = f"{photo.name} -> webp {len(convert_to_webp(photo)) / 1024:.0f} KB"
            except Exception as exc:  # noqa: BLE001 - a broken image is reported, not fatal to the listing
                photo_text = f"ERROR {exc}"
                failures += 1
        defaults = defaulted_fields(item)
        rows.append(
            (
                item.label,
                item.name_ro,
                f"{item.lat}, {item.lon}",
                "points {} / {} min{}".format(
                    item.point_value or DEFAULT_POINT_VALUE,
                    item.visit_minutes or DEFAULT_VISIT_MINUTES,
                    " (default)" if defaults else "",
                ),
                photo_text,
            )
        )
    headers = ("File", "Romanian name", "Coordinates", "Values", "Photo")
    widths = [max(len(h), *(len(r[i]) for r in rows)) for i, h in enumerate(headers)]
    fmt = "  ".join(f"{{:<{w}}}" for w in widths)
    print(fmt.format(*headers), file=out)
    print(fmt.format(*("-" * w for w in widths)), file=out)
    for r in rows:
        print(fmt.format(*r), file=out)
    print(f"\nWould create or update {len(items)} attraction(s), matching by Romanian name.", file=out)
    if qr_dir:
        print(f"Would download the QR PDFs into {qr_dir}.", file=out)
    return 1 if failures else 0


def run_import(
    items: list[Attraction],
    directory: Path,
    client: AdminClient,
    replace_photos: bool,
    qr_dir: Path | None,
    out=None,
) -> int:
    out = out or sys.stdout
    try:
        me = client.me()
    except ApiError as exc:
        if exc.status == 403:
            raise ToolError(
                "this account is not an active staff member of the Traveler admin (HTTP 403); "
                "ask for a staff row with the role city_admin or traveler_admin"
            ) from None
        if exc.status == 401:
            raise ToolError("the admin backend rejected the token (HTTP 401); sign in again") from None
        raise ToolError(f"GET /admin/me failed: {exc}") from None
    if me.get("role") not in ALLOWED_ROLES:
        raise ToolError(f"the role {me.get('role')!r} may not change attractions; it must be one of {', '.join(ALLOWED_ROLES)}")
    print(f"Signed in as {me.get('email')} ({me.get('role')}).", file=out)
    existing = client.list_attractions()
    if qr_dir:
        qr_dir.mkdir(parents=True, exist_ok=True)

    rows: list[Row] = []
    for item in items:
        row = Row(item.label, item.name_ro)
        rows.append(row)
        try:
            current = match_existing(item, existing)
            payload = build_payload(item, current)
            if current is None:
                current = client.create(payload)
                existing.append(current)
                row.result = "created"
            elif is_unchanged(payload, current):
                row.result = "unchanged"
            else:
                current = client.update(current["id"], payload)
                existing[:] = [current if e["id"] == current["id"] else e for e in existing]
                row.result = "updated"
            photo = find_photo(directory, item.number)
            if photo is None:
                row.photo = "no file"
            elif current.get("hasPhoto") and not replace_photos:
                row.photo = "skipped (has photo)"
            else:
                webp = convert_to_webp(photo)
                current = client.upload_photo(current["id"], webp)
                row.photo = f"uploaded {len(webp) / 1024:.0f} KB"
            if qr_dir:
                pdf = client.qr_pdf(current["id"])
                target = qr_dir / f"{item.number}-{item.slug}-qr-v{current['qrVersion']}.pdf"
                target.write_bytes(pdf)
                row.qr = target.name
        except (ApiError, ToolError, OSError) as exc:
            row.failed = True
            row.result = row.result if row.result != "-" else "FAILED"
            print(f"{item.label}: {exc}", file=sys.stderr)
            row.qr = row.qr if row.qr != "-" else ("FAILED" if qr_dir else "-")
    print(file=out)
    print_table(
        rows,
        ("File", "Attraction", "Result", "Photo", "QR file"),
        (lambda r: r.label, lambda r: r.name, lambda r: ("FAILED, " + r.result) if r.failed else r.result,
         lambda r: r.photo, lambda r: r.qr),
        out,
    )
    failed = [r for r in rows if r.failed]
    print(f"\n{len(rows) - len(failed)} ok, {len(failed)} failed.", file=out)
    return 1 if failed else 0


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(
        prog="import_attractions.py",
        description="Load the Traveler attractions (content/attractions/NN-*.md) into the admin backend.",
    )
    p.add_argument("--base-url", default=DEFAULT_BASE_URL, help=f"admin backend address (default {DEFAULT_BASE_URL})")
    p.add_argument("--issuer", default=DEFAULT_ISSUER, help="authentik issuer address used for sign-in")
    p.add_argument("--token-env", metavar="VAR", help="read the access token from this environment variable instead of signing in")
    p.add_argument("--dry-run", action="store_true", help="parse and validate only; no sign-in, nothing is sent")
    p.add_argument("--only", metavar="01,03", help="import only these file numbers")
    p.add_argument("--replace-photos", action="store_true", help="upload the photo even when the attraction has one")
    p.add_argument("--qr-dir", metavar="DIR", type=Path, help="download the QR code PDFs into this folder")
    p.add_argument("--attractions-dir", type=Path, default=DEFAULT_ATTRACTIONS_DIR, help="folder with the NN-*.md files and images/")
    return p


def main(argv: list[str] | None = None, open_browser: Callable[[str], object] = webbrowser.open) -> int:
    args = build_parser().parse_args(argv)
    try:
        items = load_attractions(args.attractions_dir, args.only.split(",") if args.only else None)
        problems = {i.label: validate(i) for i in items}
        for label, extra in check_unique_names(items).items():
            problems[label] += extra
        bad = {k: v for k, v in problems.items() if v}
        if bad:
            print("Validation failed, nothing was sent:", file=sys.stderr)
            for label, plist in bad.items():
                for text in plist:
                    print(f"  {label}: {text}", file=sys.stderr)
            return 1
        defaulted = {i.label: defaulted_fields(i) for i in items if defaulted_fields(i)}
        if defaulted:
            print(
                f"Warning: the files below have no pointValue/visitMinutes, so the default is used "
                f"(pointValue {DEFAULT_POINT_VALUE}, visitMinutes {DEFAULT_VISIT_MINUTES}); on an update the "
                "value already on the server is kept:",
                file=sys.stderr,
            )
            for label, fields in defaulted.items():
                print(f"  {label}: {', '.join(fields)}", file=sys.stderr)
        if args.dry_run:
            return run_dry(items, args.attractions_dir, args.qr_dir)
        check_base_url(args.base_url)
        if args.token_env:
            token = os.environ.get(args.token_env, "").strip()
            if not token:
                raise ToolError(f"environment variable {args.token_env} is empty or not set")
        else:
            token = interactive_login(args.issuer, open_browser)
        client = AdminClient(args.base_url, token)
        return run_import(items, args.attractions_dir, client, args.replace_photos, args.qr_dir)
    except ToolError as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("Interrupted.", file=sys.stderr)
        return 130


if __name__ == "__main__":
    sys.exit(main())
