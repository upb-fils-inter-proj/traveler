from pathlib import Path

import pytest

import import_attractions as ia

REAL_NAMES = {
    "01": ("Castelul Peleș", "Peleș Castle", 45.36009, 25.54273),
    "02": ("Castelul Pelișor", "Pelișor Castle", 45.36060, 25.53914),
    "03": ("Mănăstirea Sinaia", "Sinaia Monastery", 45.35533, 25.54937),
    "04": ("Cazinoul Sinaia", "Sinaia Casino", 45.35518, 25.55338),
    "05": (
        "Casa Memorială „George Enescu” (Vila Luminiș)",
        "George Enescu Memorial House (Luminiș Villa)",
        45.36635,
        25.54836,
    ),
}


def test_real_files_parse_and_validate(attractions_dir):
    items = {i.number: i for i in ia.load_attractions(attractions_dir) if i.number in REAL_NAMES}
    assert sorted(items) == sorted(REAL_NAMES)
    for number, (ro, en, lat, lon) in REAL_NAMES.items():
        item = items[number]
        assert (item.name_ro, item.name_en, item.lat, item.lon) == (ro, en, lat, lon)
        assert item.status == "researched"
        assert item.description_ro and item.description_en
        assert ia.validate(item) == []
        # The files have no pointValue, visitMinutes or history.
        assert item.point_value is None and item.visit_minutes is None
        assert item.history_ro is None and item.history_en is None


def test_real_file_descriptions_and_sources(attractions_dir):
    peles = ia.parse_attraction(attractions_dir / "01-peles-castle.md")
    assert peles.description_ro.startswith("Castelul Peleș se află pe Aleea Peleșului")
    assert peles.description_en.startswith("Peleș Castle stands on Aleea Peleșului")
    assert "## " not in peles.description_en
    assert peles.sources.startswith("Sources read on 2026-11-18.")
    assert "The central tower is 66 metres high: https://agerpres.ro" in peles.sources
    assert "<" not in peles.sources and "|" not in peles.sources
    # One line per fact (8 rows) plus the header line.
    assert len(peles.sources.splitlines()) == 9


FIXTURE = """---
id: test-place
order: 6
name:
  ro: "Locul: test"   # quoted with a colon
  en: Test Place
coordinates:
  lat: 45.4
  lon: 25.5
pointValue: 25
visitMinutes: 40
status: researched
---

## Description (RO)

Text RO.

## Description (EN)

Text EN
on two lines.

## History (EN)

Long history.

## Facts

| fact | source 1 | source 2 |
| --- | --- | --- |
| A fact | <https://a.example/x> | <https://b.example/y?q=1> |
"""


def write(tmp_path: Path, name: str, text: str) -> Path:
    path = tmp_path / name
    path.write_text(text, encoding="utf-8")
    return path


def test_fixture_with_optional_fields(tmp_path):
    item = ia.parse_attraction(write(tmp_path, "06-test-place.md", FIXTURE))
    assert item.problems == []
    assert item.name_ro == "Locul: test"
    assert item.point_value == 25 and item.visit_minutes == 40
    assert item.description_en == "Text EN\non two lines."
    assert item.history_en == "Long history." and item.history_ro is None
    assert item.sources == "Sources.\nA fact: https://a.example/x ; https://b.example/y?q=1"
    assert ia.validate(item) == []


def test_bad_file_name(tmp_path):
    with pytest.raises(ia.ToolError):
        ia.parse_attraction(write(tmp_path, "notes.md", FIXTURE))


def test_missing_front_matter_is_a_problem(tmp_path):
    item = ia.parse_attraction(write(tmp_path, "06-x.md", "## Description (RO)\n\nx\n"))
    assert item.problems and "front matter" in item.problems[0]


def test_non_numeric_values_are_problems(tmp_path):
    text = FIXTURE.replace("pointValue: 25", "pointValue: lots").replace("lat: 45.4", "lat: north")
    item = ia.parse_attraction(write(tmp_path, "06-test-place.md", text))
    assert any("pointValue" in p for p in item.problems)
    assert any("coordinates.lat" in p for p in item.problems)


def test_order_and_id_must_match_the_file_name(tmp_path):
    text = FIXTURE.replace("order: 6", "order: 7").replace("id: test-place", "id: other")
    item = ia.parse_attraction(write(tmp_path, "06-test-place.md", text))
    assert any("order" in p for p in item.problems)
    assert any("id" in p for p in item.problems)


def test_only_filter(attractions_dir):
    items = ia.load_attractions(attractions_dir, ["01", "3"])
    assert [i.number for i in items] == ["01", "03"]
    with pytest.raises(ia.ToolError):
        ia.load_attractions(attractions_dir, ["99"])


def test_missing_folder(tmp_path):
    with pytest.raises(ia.ToolError):
        ia.load_attractions(tmp_path / "nope")
