import dataclasses

import import_attractions as ia


def good(**changes) -> ia.Attraction:
    base = ia.Attraction(
        number="06",
        slug="x",
        path=None,
        name_ro="Nume",
        name_en="Name",
        description_ro="Descriere",
        description_en="Description",
        lat=45.36,
        lon=25.54,
        status="researched",
    )
    return dataclasses.replace(base, **changes)


def has(problems, text):
    return any(text in p for p in problems)


def test_good_attraction_passes():
    assert ia.validate(good()) == []


def test_name_limits():
    assert has(ia.validate(good(name_ro="")), "name (RO)")
    assert has(ia.validate(good(name_en="x" * 121)), "name (EN)")
    assert ia.validate(good(name_en="x" * 120)) == []


def test_description_limits():
    assert has(ia.validate(good(description_ro="")), "description (RO)")
    assert has(ia.validate(good(description_en="x" * 4001)), "description (EN)")
    assert ia.validate(good(description_en="x" * 4000)) == []


def test_long_text_limits():
    assert has(ia.validate(good(history_ro="x" * 20001)), "history (RO)")
    assert has(ia.validate(good(sources="x" * 20001)), "sources")
    assert ia.validate(good(history_ro="x" * 20000)) == []


def test_coordinate_range_and_area():
    assert has(ia.validate(good(lat=91)), "outside -90..90")
    assert has(ia.validate(good(lon=181)), "outside -180..180")
    assert has(ia.validate(good(lat=44.43)), "Sinaia/Bucegi")  # Bucharest
    assert has(ia.validate(good(lon=25.7)), "Sinaia/Bucegi")
    assert ia.validate(good(lat=45.30, lon=25.62)) == []  # box edges are inside
    assert has(ia.validate(good(lat=None)), "required")


def test_values_must_be_positive():
    assert has(ia.validate(good(point_value=0)), "pointValue")
    assert has(ia.validate(good(visit_minutes=-5)), "visitMinutes")
    assert ia.validate(good(point_value=5, visit_minutes=1)) == []


def test_status_must_be_researched_or_approved():
    assert has(ia.validate(good(status="proposed")), "status")
    assert ia.validate(good(status="approved")) == []


def test_duplicate_romanian_names_across_files():
    a, b = good(number="06", slug="a"), good(number="07", slug="b", name_ro="  Nume ")
    assert ia.check_unique_names([a, b]) == {"07-b": ["same Romanian name as 06-a"]}


def test_defaulted_fields():
    assert ia.defaulted_fields(good()) == ["pointValue=10", "visitMinutes=15"]
    assert ia.defaulted_fields(good(point_value=3, visit_minutes=4)) == []
