"""A tiny in-memory fake of the admin API, enough for the end-to-end test."""

import http.server
import json
import re
import threading
import uuid

TOKEN = "test-token"


class FakeAdmin:
    def __init__(self, role="city_admin"):
        self.role = role
        self.attractions: dict[str, dict] = {}
        self.photos: dict[str, bytes] = {}
        self.calls: list[tuple[str, str]] = []
        self.version = 0
        outer = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _send(self, status, body=b"", ctype="application/json", extra=None):
                if not isinstance(body, bytes):
                    body = json.dumps(body).encode()
                self.send_response(status)
                self.send_header("Content-Type", ctype)
                self.send_header("Content-Length", str(len(body)))
                for k, v in (extra or {}).items():
                    self.send_header(k, v)
                self.end_headers()
                self.wfile.write(body)

            def _problem(self, status, detail, errors=None):
                body = {"status": status, "title": "error", "detail": detail}
                if errors:
                    body["errors"] = errors
                self._send(status, body, "application/problem+json")

            def _handle(self, method):
                path = self.path.split("?")[0]
                outer.calls.append((method, path))
                length = int(self.headers.get("Content-Length") or 0)
                raw = self.rfile.read(length) if length else b""
                if self.headers.get("Authorization") != f"Bearer {TOKEN}":
                    return self._problem(401, "bad token")
                if path == "/admin/me" and method == "GET":
                    if outer.role == "none":
                        return self._problem(403, "not staff")
                    return self._send(200, {"email": "staff@example.org", "role": outer.role})
                if outer.role not in ("city_admin", "traveler_admin"):
                    return self._problem(403, "forbidden")
                if path == "/admin/attractions" and method == "GET":
                    items = sorted(outer.attractions.values(), key=lambda a: a["translations"]["ro"]["name"])
                    return self._send(200, {"items": items})
                if path == "/admin/attractions" and method == "POST":
                    return self._save(None, raw)
                m = re.fullmatch(r"/admin/attractions/([^/]+)(/photo|/qr-code\.pdf)?", path)
                if not m or m.group(1) not in outer.attractions:
                    return self._problem(404, "not found")
                aid, sub = m.group(1), m.group(2)
                if sub is None and method == "PUT":
                    return self._save(aid, raw)
                if sub == "/photo" and method == "PUT":
                    if self.headers.get("Content-Type") != "image/webp":
                        return self._problem(415, "The photo must be sent as image/webp.")
                    if len(raw) > 5 * 1024 * 1024:
                        return self._problem(413, "The photo must be at most 5 MB.")
                    if not (raw[:4] == b"RIFF" and raw[8:12] == b"WEBP"):
                        return self._problem(415, "not WebP")
                    outer.photos[aid] = raw
                    outer._touch(aid, hasPhoto=True)
                    return self._send(200, outer.attractions[aid])
                if sub == "/qr-code.pdf" and method == "GET":
                    a = outer.attractions[aid]
                    return self._send(200, b"%%PDF-1.4 fake v%d" % a["qrVersion"], "application/pdf")
                self._problem(405, "method not allowed")

            def _save(self, aid, raw):
                body = json.loads(raw)
                errors = []
                for lang in ("ro", "en"):
                    t = (body.get("translations") or {}).get(lang) or {}
                    if not 1 <= len(t.get("name") or "") <= 120:
                        errors.append({"field": f"translations.{lang}.name", "message": "size must be between 1 and 120"})
                    if not 1 <= len(t.get("description") or "") <= 4000:
                        errors.append({"field": f"translations.{lang}.description", "message": "size must be between 1 and 4000"})
                if errors:
                    return self._problem(400, "Validation failed", errors)
                if aid is None:
                    aid = str(uuid.uuid4())
                    outer.attractions[aid] = {"id": aid, "status": "open", "qrVersion": 1, "hasPhoto": False,
                                              "dangerRadiusM": 100, "dangerFlag": False, "dangerMessage": None}
                    status = 201
                else:
                    status = 200
                outer._touch(aid, location=body["location"], pointValue=body["pointValue"],
                             visitMinutes=body.get("visitMinutes", 15), translations=body["translations"])
                self._send(status, outer.attractions[aid])

            def do_GET(self):
                self._handle("GET")

            def do_POST(self):
                self._handle("POST")

            def do_PUT(self):
                self._handle("PUT")

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = f"http://127.0.0.1:{self.server.server_port}"
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def _touch(self, aid, **fields):
        self.version += 1
        self.attractions[aid].update(fields)
        self.attractions[aid]["version"] = self.version

    def count(self, method, path_prefix):
        return sum(1 for m, p in self.calls if m == method and p.startswith(path_prefix))

    def close(self):
        self.server.shutdown()
        self.server.server_close()
