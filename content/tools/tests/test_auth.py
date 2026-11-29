import base64
import hashlib
import http.server
import json
import socket
import threading
import urllib.parse
import urllib.request

import pytest

import import_attractions as ia


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def test_pkce_challenge_is_s256_of_the_verifier():
    verifier, challenge = ia.pkce_pair()
    assert 43 <= len(verifier) <= 128
    digest = hashlib.sha256(verifier.encode()).digest()
    assert challenge == base64.urlsafe_b64encode(digest).rstrip(b"=").decode()
    assert "=" not in challenge


class FakeIssuer:
    """Discovery and token endpoint of a fake authentik."""

    def __init__(self):
        self.token_requests = []
        outer = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                base = f"http://127.0.0.1:{outer.server.server_port}"
                self._send({"authorization_endpoint": base + "/authorize", "token_endpoint": base + "/token"})

            def do_POST(self):
                length = int(self.headers["Content-Length"])
                form = {k: v[0] for k, v in urllib.parse.parse_qs(self.rfile.read(length).decode()).items()}
                outer.token_requests.append(form)
                self._send({"access_token": "fake-access-token", "token_type": "Bearer"})

            def _send(self, data):
                body = json.dumps(data).encode()
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

            def log_message(self, *a):
                pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = f"http://127.0.0.1:{self.server.server_port}/application/o/traveler-admin/"
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def close(self):
        self.server.shutdown()
        self.server.server_close()


@pytest.fixture
def issuer():
    fake = FakeIssuer()
    yield fake
    fake.close()


def test_interactive_login_full_flow(issuer, capsys):
    seen = {}

    def browser(url):
        query = {k: v[0] for k, v in urllib.parse.parse_qs(urllib.parse.urlparse(url).query).items()}
        seen.update(query)
        callback = f"{query['redirect_uri']}?code=abc123&state={query['state']}"
        page = urllib.request.urlopen(callback).read().decode()
        seen["page"] = page

    port = free_port()
    token = ia.interactive_login(issuer.url, open_browser=browser, port=port, timeout=10)
    assert token == "fake-access-token"
    assert seen["client_id"] == "traveler-admin"
    assert seen["scope"] == "openid profile email offline_access"
    assert seen["code_challenge_method"] == "S256"
    assert seen["redirect_uri"] == f"http://localhost:{port}/auth/callback"
    assert "close this tab" in seen["page"]
    form = issuer.token_requests[0]
    assert form["grant_type"] == "authorization_code" and form["code"] == "abc123"
    digest = hashlib.sha256(form["code_verifier"].encode()).digest()
    assert base64.urlsafe_b64encode(digest).rstrip(b"=").decode() == seen["code_challenge"]
    # The token is never printed.
    captured = capsys.readouterr()
    assert "fake-access-token" not in captured.out + captured.err


def test_wrong_state_is_rejected(issuer):
    def browser(url):
        redirect = urllib.parse.parse_qs(urllib.parse.urlparse(url).query)["redirect_uri"][0]
        urllib.request.urlopen(f"{redirect}?code=abc&state=forged").read()

    with pytest.raises(ia.ToolError, match="state"):
        ia.interactive_login(issuer.url, open_browser=browser, port=free_port(), timeout=10)
    assert issuer.token_requests == []


def test_refused_sign_in_is_reported(issuer):
    def browser(url):
        redirect = urllib.parse.parse_qs(urllib.parse.urlparse(url).query)["redirect_uri"][0]
        urllib.request.urlopen(f"{redirect}?error=access_denied").read()

    with pytest.raises(ia.ToolError, match="access_denied"):
        ia.interactive_login(issuer.url, open_browser=browser, port=free_port(), timeout=10)


def test_timeout(issuer):
    with pytest.raises(ia.ToolError, match="timed out"):
        ia.interactive_login(issuer.url, open_browser=lambda url: None, port=free_port(), timeout=1.5)
