import io

import pytest
from PIL import Image

import import_attractions as ia


def webp_size(data: bytes):
    with Image.open(io.BytesIO(data)) as img:
        return img.format, img.size


def test_real_photos_convert(attractions_dir):
    for number in ("01", "02", "03", "04", "05"):
        source = ia.find_photo(attractions_dir, number)
        assert source is not None
        data = ia.convert_to_webp(source)
        assert data[:4] == b"RIFF" and data[8:12] == b"WEBP"
        assert ia.is_webp(data)
        assert len(data) < ia.PHOTO_MAX_BYTES
        with Image.open(source) as original:
            assert webp_size(data) == ("WEBP", original.size)  # small photos are not scaled up


def test_large_photo_is_scaled_to_1600(tmp_path):
    path = tmp_path / "07-big.jpg"
    Image.effect_noise((3000, 2000), 60).convert("RGB").save(path, "JPEG")
    data = ia.convert_to_webp(path)
    assert ia.is_webp(data) and len(data) < ia.PHOTO_MAX_BYTES
    assert webp_size(data) == ("WEBP", (1600, 1067))


def test_tall_photo_longer_side_is_height(tmp_path):
    path = tmp_path / "07-tall.jpg"
    Image.new("RGB", (1000, 4000), "green").save(path, "JPEG")
    assert webp_size(ia.convert_to_webp(path))[1] == (400, 1600)


def test_not_an_image_raises(tmp_path):
    path = tmp_path / "07-bad.jpg"
    path.write_bytes(b"not an image")
    with pytest.raises(Exception):
        ia.convert_to_webp(path)


def test_is_webp():
    assert ia.is_webp(b"RIFF\x00\x00\x00\x00WEBPVP8 ")
    assert not ia.is_webp(b"\xff\xd8\xff\xe0 JPEG data....")
    assert not ia.is_webp(b"")


def test_find_photo_matches_by_number(attractions_dir, tmp_path):
    assert ia.find_photo(attractions_dir, "04").name == "04-sinaia-casino.jpg"
    assert ia.find_photo(tmp_path, "04") is None
