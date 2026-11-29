import shutil

import pytest

import import_attractions as ia
from fake_admin import TOKEN, FakeAdmin


@pytest.fixture
def api():
    fake = FakeAdmin()
    yield fake
    fake.close()


@pytest.fixture
def content(tmp_path, attractions_dir):
    """A copy of the real files and photos, so a test can edit them."""
    target = tmp_path / "attractions"
    shutil.copytree(attractions_dir, target, ignore=shutil.ignore_patterns("0[6-9]-*", "10-*"))
    return target


@pytest.fixture(autouse=True)
def token_env(monkeypatch):
    monkeypatch.setenv("TRAVELER_TEST_TOKEN", TOKEN)


def run(api, content, *extra):
    return ia.main(["--base-url", api.url, "--token-env", "TRAVELER_TEST_TOKEN",
                    "--attractions-dir", str(content), *extra])


def test_import_twice_creates_no_duplicates(api, content, capsys):
    assert run(api, content) == 0
    out = capsys.readouterr().out
    assert len(api.attractions) == 5
    assert out.count("created") == 5 and "uploaded" in out
    assert len(api.photos) == 5 and all(p[:4] == b"RIFF" for p in api.photos.values())
    ids = set(api.attractions)

    api.calls.clear()
    assert run(api, content) == 0
    out = capsys.readouterr().out
    assert set(api.attractions) == ids and len(api.attractions) == 5
    assert out.count("unchanged") == 5 and "created" not in out
    assert "skipped (has photo)" in out
    assert api.count("POST", "/admin/attractions") == 0
    assert api.count("PUT", "/admin/attractions") == 0  # no update, no photo upload


def test_changed_file_is_updated_in_place(api, content, capsys):
    assert run(api, content) == 0
    path = content / "02-pelisor-castle.md"
    path.write_text(path.read_text(encoding="utf-8").replace("lat: 45.36060", "lat: 45.36070"), encoding="utf-8")
    capsys.readouterr()
    api.calls.clear()
    assert run(api, content) == 0
    out = capsys.readouterr().out
    assert out.count("updated") == 1 and out.count("unchanged") == 4
    updated = next(a for a in api.attractions.values() if a["translations"]["ro"]["name"] == "Castelul Pelișor")
    assert updated["location"]["lat"] == 45.3607
    assert len(api.attractions) == 5
    assert api.count("PUT", "/admin/attractions") == 1


def test_server_values_the_file_lacks_are_kept(api, content):
    assert run(api, content) == 0
    first = next(iter(api.attractions.values()))
    first["pointValue"], first["visitMinutes"] = 40, 60
    path = content / "01-peles-castle.md"
    path.write_text(path.read_text(encoding="utf-8").replace("45.36009", "45.36010"), encoding="utf-8")
    assert run(api, content) == 0
    peles = next(a for a in api.attractions.values() if a["translations"]["ro"]["name"] == "Castelul Peleș")
    assert peles["pointValue"] == 40 and peles["visitMinutes"] == 60


def test_replace_photos(api, content):
    assert run(api, content, "--only", "01") == 0
    api.calls.clear()
    assert run(api, content, "--only", "01") == 0
    assert api.count("PUT", "/admin/attractions") == 0
    assert run(api, content, "--only", "01", "--replace-photos") == 0
    assert api.count("PUT", "/admin/attractions") == 1


def test_only_limits_the_run(api, content):
    assert run(api, content, "--only", "01,03") == 0
    assert sorted(a["translations"]["ro"]["name"] for a in api.attractions.values()) == [
        "Castelul Peleș", "Mănăstirea Sinaia"]


def test_qr_pdfs_are_downloaded(api, content, tmp_path):
    qr = tmp_path / "qr"
    assert run(api, content, "--qr-dir", str(qr)) == 0
    assert sorted(p.name for p in qr.iterdir()) == [
        "01-peles-castle-qr-v1.pdf",
        "02-pelisor-castle-qr-v1.pdf",
        "03-sinaia-monastery-qr-v1.pdf",
        "04-sinaia-casino-qr-v1.pdf",
        "05-george-enescu-memorial-house-qr-v1.pdf",
    ]
    assert (qr / "01-peles-castle-qr-v1.pdf").read_bytes().startswith(b"%PDF")
    # A new QR version changes the file name on the next run.
    for a in api.attractions.values():
        a["qrVersion"] = 2
    assert run(api, content, "--qr-dir", str(qr)) == 0
    assert (qr / "01-peles-castle-qr-v2.pdf").exists()


def test_403_on_me_stops_before_any_change(api, content, capsys):
    api.role = "none"
    assert run(api, content) == 1
    assert "not an active staff member" in capsys.readouterr().err
    assert api.attractions == {} and api.count("POST", "/admin/attractions") == 0


def test_partner_role_is_refused(api, content, capsys):
    api.role = "partner"
    assert run(api, content) == 1
    assert "partner" in capsys.readouterr().err and api.attractions == {}


def test_bad_token_is_reported(api, content, capsys, monkeypatch):
    monkeypatch.setenv("TRAVELER_TEST_TOKEN", "wrong")
    assert run(api, content) == 1
    assert "HTTP 401" in capsys.readouterr().err


def test_api_validation_error_is_printed_and_exit_code_is_nonzero(api, content, capsys, monkeypatch):
    def rejecting(self, payload):
        raise ia.ApiError(400, "HTTP 400: Validation failed [translations.ro.name: size must be between 1 and 120]")

    monkeypatch.setattr(ia.AdminClient, "create", rejecting)
    assert run(api, content, "--only", "01") == 1
    err = capsys.readouterr().err
    assert "Validation failed" in err and "translations.ro.name" in err


def test_failure_of_one_attraction_does_not_stop_the_others(api, content, capsys):
    # A 4001 character description passes no validation, so break it on the server side instead:
    # remove a photo file's content so conversion fails for 02 only.
    (content / "images" / "02-pelisor-castle.jpg").write_bytes(b"broken")
    assert run(api, content) == 1
    out = capsys.readouterr()
    assert "FAILED" in out.out and "02-pelisor-castle" in out.err
    assert len(api.attractions) == 5 and len(api.photos) == 4


def test_validation_failure_sends_nothing(api, content, capsys):
    path = content / "03-sinaia-monastery.md"
    path.write_text(path.read_text(encoding="utf-8").replace("lat: 45.35533", "lat: 47.0"), encoding="utf-8")
    assert run(api, content) == 1
    assert "Sinaia/Bucegi" in capsys.readouterr().err
    assert api.calls == []


def test_dry_run_needs_no_token_and_makes_no_calls(api, content, capsys, monkeypatch):
    monkeypatch.delenv("TRAVELER_TEST_TOKEN")
    assert ia.main(["--dry-run", "--base-url", api.url, "--attractions-dir", str(content)]) == 0
    out = capsys.readouterr().out
    assert "Dry run" in out and "Castelul Peleș" in out and "webp" in out
    assert api.calls == []


def test_missing_token_env(api, content, capsys, monkeypatch):
    monkeypatch.delenv("TRAVELER_TEST_TOKEN")
    assert run(api, content) == 1
    assert "TRAVELER_TEST_TOKEN" in capsys.readouterr().err
