"""Same-fire grouping and photo fingerprints (no trained model needed)."""
import io
import os
import random

os.environ["EUREKA_ENABLED"] = "false"

import pytest
from fastapi.testclient import TestClient
from PIL import Image, ImageDraw, ImageEnhance

from incident_tools import fingerprint, fingerprint_distance
from main import app


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setenv("FIRE_MODEL_PATH", str(tmp_path / "no-model.pt"))  # these features work without a model
    with TestClient(app) as test_client:
        yield test_client


def scene(seed: int, size=(400, 300)) -> Image.Image:
    rng = random.Random(seed)
    image = Image.new("RGB", size)
    draw = ImageDraw.Draw(image)
    for y in range(size[1]):
        draw.line([(0, y), (size[0], y)], fill=(rng.randint(0, 40) + y // 3, 80, 160 - y // 3))
    for _ in range(12):
        x, y = rng.randint(0, size[0]), rng.randint(0, size[1])
        draw.rectangle([x, y, x + rng.randint(20, 120), y + rng.randint(20, 90)],
                       fill=(rng.randint(0, 255), rng.randint(0, 255), rng.randint(0, 255)))
    return image


def encode(image: Image.Image, fmt="JPEG", **options) -> bytes:
    buffer = io.BytesIO()
    image.save(buffer, fmt, **options)
    return buffer.getvalue()


# ---------------------------------------------------------------- fingerprints

def test_resaved_resized_and_brightened_copies_keep_nearly_the_same_fingerprint():
    original = scene(1)
    copies = [
        Image.open(io.BytesIO(encode(original, quality=35))),
        original.resize((200, 150)),
        ImageEnhance.Brightness(original).enhance(1.15),
    ]
    for copy in copies:
        assert fingerprint_distance(fingerprint(original), fingerprint(copy)) <= 10


def test_different_photos_get_different_fingerprints():
    assert fingerprint_distance(fingerprint(scene(1)), fingerprint(scene(2))) > 10


def test_fingerprint_endpoint_and_compare(client):
    first = client.post("/photos/fingerprint", files={"image": ("a.jpg", encode(scene(3)), "image/jpeg")}).json()
    again = client.post("/photos/fingerprint",
                        files={"image": ("b.png", encode(scene(3).resize((300, 225)), "PNG"), "image/png")}).json()
    other = client.post("/photos/fingerprint", files={"image": ("c.jpg", encode(scene(4)), "image/jpeg")}).json()
    assert first["algorithm"] == "phash-64" and len(first["fingerprint"]) == 16
    same = client.post("/photos/compare", json={"first": first["fingerprint"], "second": again["fingerprint"]}).json()
    assert same["samePhoto"] is True
    different = client.post("/photos/compare", json={"first": first["fingerprint"], "second": other["fingerprint"]})
    assert different.json()["samePhoto"] is False


def test_fingerprint_rejects_bad_input(client):
    assert client.post("/photos/fingerprint", files={"image": ("x.jpg", b"nope", "image/jpeg")}).status_code == 400
    assert client.post("/photos/compare", json={"first": "xyz", "second": "0" * 16}).status_code == 422


# ---------------------------------------------------------------- same-fire grouping

def report(id, lat, lon, when):
    return {"id": id, "latitude": lat, "longitude": lon, "occurredAt": when}


def test_near_reports_are_grouped_and_far_ones_are_not(client):
    body = {"reports": [
        report(1, 36.7800, 8.6900, "2026-11-30T14:00:00Z"),
        report(2, 36.7850, 8.6950, "2026-11-30T15:30:00Z"),   # ~0.7 km, 1.5 h later: same fire
        report(3, 36.4000, 10.1100, "2026-11-30T14:10:00Z"),  # other governorate: different fire
        report(4, 36.7810, 8.6910, "2026-12-02T14:00:00Z"),   # same place, two days later: different fire
    ]}
    result = client.post("/incidents/group", json=body).json()
    assert result["groups"][0]["incidentIds"] == [1, 2]
    assert result["groups"][0]["likelySameFire"] is True
    assert 0.5 < result["groups"][0]["maxSpreadKm"] < 1.0
    assert result["groups"][0]["firstSeen"].startswith("2026-11-30T14:00")
    assert sorted(g["incidentIds"] for g in result["groups"][1:]) == [[3], [4]]
    assert result["reportsInSharedGroups"] == 2


def test_a_spreading_fire_stays_one_group(client):
    # Each report is ~1.5 km from the next, so the first and last (~3 km apart) are linked through the middle.
    body = {"reports": [report(1, 36.70, 8.70, "2026-11-30T10:00:00Z"),
                        report(2, 36.7135, 8.70, "2026-11-30T11:00:00Z"),
                        report(3, 36.727, 8.70, "2026-11-30T12:00:00Z")]}
    assert client.post("/incidents/group", json=body).json()["groups"][0]["incidentIds"] == [1, 2, 3]


def test_dates_only_match_same_or_neighbouring_day(client):
    body = {"reports": [report(1, 36.78, 8.69, "2026-11-30"), report(2, 36.781, 8.691, "2026-12-01"),
                        report(3, 36.782, 8.692, "2026-12-05")]}
    groups = client.post("/incidents/group", json=body).json()["groups"]
    assert groups[0]["incidentIds"] == [1, 2]
    assert groups[1]["incidentIds"] == [3]


def test_settings_change_the_grouping(client):
    body = {"reports": [report(1, 36.70, 8.70, "2026-11-30T10:00:00Z"),
                        report(2, 36.73, 8.70, "2026-11-30T10:30:00Z")]}  # ~3.3 km apart
    assert len(client.post("/incidents/group", json=body).json()["groups"]) == 2
    assert len(client.post("/incidents/group", json={**body, "maxDistanceKm": 5}).json()["groups"]) == 1


def test_grouping_validates_input(client):
    assert client.post("/incidents/group", json={"reports": []}).json()["groups"] == []
    duplicate = {"reports": [report(1, 36.7, 8.7, "2026-11-30"), report(1, 36.7, 8.7, "2026-11-30")]}
    assert client.post("/incidents/group", json=duplicate).status_code == 400
    bad_latitude = {"reports": [report(1, 95, 8.7, "2026-11-30")]}
    assert client.post("/incidents/group", json=bad_latitude).status_code == 422
    assert client.post("/incidents/group", json={"reports": [], "maxDistanceKm": 0}).status_code == 422


# ---------------------------------------------------------------- camera metadata (EXIF)

def phone_photo() -> bytes:
    """A JPEG carrying the EXIF a phone camera writes: date taken, device, GPS."""
    image = scene(7)
    exif = Image.Exif()
    exif[271], exif[272] = "samsung", "SM-A546B"
    exif.get_ifd(0x8769)[36867] = "2026:12:13 14:20:05"
    exif.get_ifd(0x8769)[36881] = "+01:00"
    gps = exif.get_ifd(0x8825)
    gps[1], gps[2], gps[3], gps[4] = "N", (36.0, 46.0, 40.0), "E", (8.0, 41.0, 24.0)
    return encode(image, exif=exif.tobytes())


def test_camera_data_is_read_from_a_phone_photo(client):
    camera = client.post("/photos/fingerprint", files={"image": ("p.jpg", phone_photo(), "image/jpeg")}).json()["camera"]
    assert camera["hasCameraData"] is True
    assert camera["takenAt"] == "2026-12-13T14:20:05+01:00"
    assert (camera["cameraMake"], camera["cameraModel"]) == ("samsung", "SM-A546B")
    assert camera["latitude"] == pytest.approx(36.777778, abs=1e-5)
    assert camera["longitude"] == pytest.approx(8.69, abs=1e-5)


def test_internet_style_image_has_no_camera_data(client):
    camera = client.post("/photos/fingerprint", files={"image": ("web.png", encode(scene(8), "PNG"), "image/png")}).json()["camera"]
    assert camera == {"takenAt": None, "cameraMake": None, "cameraModel": None, "software": None,
                      "latitude": None, "longitude": None, "hasCameraData": False}


def test_southern_and_western_gps_are_negative():
    image = scene(9)
    exif = Image.Exif()
    gps = exif.get_ifd(0x8825)
    gps[1], gps[2], gps[3], gps[4] = "S", (33.0, 30.0, 0.0), "W", (70.0, 15.0, 0.0)
    reopened = Image.open(io.BytesIO(encode(image, exif=exif.tobytes())))
    from incident_tools import camera_metadata
    data = camera_metadata(reopened)
    assert (data["latitude"], data["longitude"]) == (-33.5, -70.25)
    assert data["hasCameraData"] is False  # GPS alone is not proof of a camera
