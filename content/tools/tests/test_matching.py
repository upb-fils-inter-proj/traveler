import pytest

import import_attractions as ia
from test_validation import good


def server_item(name, **extra):
    base = {
        "id": "id-" + name,
        "location": {"lat": 45.36, "lon": 25.54},
        "pointValue": 10,
        "visitMinutes": 15,
        "translations": {
            "ro": {"name": name, "description": "Descriere", "history": None, "sources": None},
            "en": {"name": "Name", "description": "Description", "history": None, "sources": None},
        },
    }
    base.update(extra)
    return base


def test_match_is_exact_after_trimming():
    existing = [server_item("Alt nume"), server_item("Nume")]
    assert ia.match_existing(good(name_ro="  Nume  "), existing)["id"] == "id-Nume"
    assert ia.match_existing(good(name_ro="nume"), existing) is None  # case matters
    assert ia.match_existing(good(name_ro="Num"), existing) is None


def test_match_ignores_unicode_composition():
    composed = "Castelul Pele\u0219"
    decomposed = "Castelul Pele" + "s\u0326"  # s + combining comma below
    existing = [server_item(composed)]
    assert ia.match_existing(good(name_ro=decomposed), existing) is not None


def test_duplicate_names_on_server_are_an_error():
    with pytest.raises(ia.ToolError):
        ia.match_existing(good(), [server_item("Nume"), server_item("Nume ")])


def test_payload_for_create_uses_defaults():
    payload = ia.build_payload(good())
    assert payload["pointValue"] == 10 and payload["visitMinutes"] == 15
    assert payload["location"] == {"lat": 45.36, "lon": 25.54}
    assert payload["translations"]["ro"]["name"] == "Nume"
    assert payload["translations"]["en"]["history"] is None


def test_payload_for_update_keeps_server_values_the_file_lacks():
    current = server_item("Nume", pointValue=40, visitMinutes=60)
    current["translations"]["ro"]["history"] = "Edited in the admin"
    payload = ia.build_payload(good(), current)
    assert payload["pointValue"] == 40 and payload["visitMinutes"] == 60
    assert payload["translations"]["ro"]["history"] == "Edited in the admin"


def test_file_values_win_over_the_server():
    current = server_item("Nume", pointValue=40)
    payload = ia.build_payload(good(point_value=25, history_ro="From file"), current)
    assert payload["pointValue"] == 25
    assert payload["translations"]["ro"]["history"] == "From file"


def test_unchanged_detection():
    item = good()
    current = server_item("Nume")
    assert ia.is_unchanged(ia.build_payload(item, current), current)
    changed = good(description_ro="Altă descriere")
    assert not ia.is_unchanged(ia.build_payload(changed, current), current)
    moved = good(lat=45.37)
    assert not ia.is_unchanged(ia.build_payload(moved, current), current)


def test_unchanged_treats_empty_and_null_alike():
    current = server_item("Nume")
    current["translations"]["ro"]["history"] = ""
    assert ia.is_unchanged(ia.build_payload(good(), current), current)


def test_problem_text_shows_detail_and_field_errors():
    body = (
        b'{"status":400,"title":"Bad Request","detail":"Validation failed",'
        b'"errors":[{"field":"translations.ro.name","message":"must not be blank"}]}'
    )
    text = ia.problem_text(400, body)
    assert "Validation failed" in text and "translations.ro.name: must not be blank" in text
    assert ia.problem_text(502, b"<html>bad gateway</html>").startswith("HTTP 502")


def test_base_url_check():
    ia.check_base_url("https://example.org")
    ia.check_base_url("http://localhost:8080")
    with pytest.raises(ia.ToolError):
        ia.check_base_url("http://example.org")
