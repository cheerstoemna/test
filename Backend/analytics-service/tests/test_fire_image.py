"""Fire photo analysis: training script and /predict/fire-image endpoint.

Uses a tiny synthetic dataset (orange/red "fire" pictures vs green/blue "no fire" pictures), so the tests
run in seconds without the real dataset. They check the plumbing and the API contract, not real accuracy.
"""
import io
import json
import os
import random

os.environ["EUREKA_ENABLED"] = "false"

import pytest
from fastapi.testclient import TestClient
from PIL import Image, ImageDraw

from main import app
from training import train


def picture(fire: bool, seed: int, size=(96, 72), fmt="JPEG") -> bytes:
    rng = random.Random(seed)
    background = (rng.randint(60, 120), rng.randint(20, 50), 0) if fire else (20, rng.randint(90, 160), rng.randint(40, 140))
    image = Image.new("RGB", size, background)
    draw = ImageDraw.Draw(image)
    for _ in range(6):
        x, y = rng.randint(0, size[0]), rng.randint(0, size[1])
        colour = (255, rng.randint(80, 200), 0) if fire else (rng.randint(0, 80), 200, rng.randint(50, 255))
        draw.ellipse([x, y, x + rng.randint(8, 30), y + rng.randint(8, 30)], fill=colour)
    buffer = io.BytesIO()
    image.save(buffer, fmt)
    return buffer.getvalue()


@pytest.fixture(scope="session")
def trained_model(tmp_path_factory):
    root = tmp_path_factory.mktemp("data")
    for name, fire in (("fire", True), ("no_fire", False)):
        folder = root / "dataset" / name
        folder.mkdir(parents=True)
        for i in range(20):
            (folder / f"{i}.jpg").write_bytes(picture(fire, i + (0 if fire else 1000)))
    (root / "dataset" / "fire" / "broken.jpg").write_bytes(b"not an image")
    (root / "dataset" / "fire" / "copy.jpg").write_bytes((root / "dataset" / "fire" / "0.jpg").read_bytes())
    out = root / "models" / "fire_cnn.pt"
    report = train.main(["--data", str(root / "dataset"), "--out", str(out), "--epochs", "3",
                         "--batch-size", "8", "--version", "fire-cnn-test"])
    return out, report


@pytest.fixture
def client(trained_model, monkeypatch):
    monkeypatch.setenv("FIRE_MODEL_PATH", str(trained_model[0]))
    with TestClient(app) as test_client:
        yield test_client


def test_training_writes_model_and_report(trained_model):
    out, report = trained_model
    assert out.is_file()
    saved = json.loads(out.with_name("fire_cnn_report.json").read_text(encoding="utf-8"))
    assert saved["classes"] == ["FIRE", "NO_FIRE"]
    assert saved["dataset"]["skipped"] == {"unreadable": 1, "duplicate": 1}
    split = saved["dataset"]["split"]
    assert split["train"] + split["validation"] + split["test"] == 40
    assert 0.0 <= report["test"]["accuracy"] <= 1.0
    assert len(report["test"]["confusionMatrix"]["rowsAreTruth"]) == 2


def test_predicts_label_confidence_and_version(client):
    response = client.post("/predict/fire-image", files={"image": ("fire.jpg", picture(True, 5), "image/jpeg")})
    assert response.status_code == 200
    body = response.json()
    assert body["label"] in {"FIRE", "NO_FIRE"}
    assert 0.5 <= body["confidence"] <= 1.0
    assert set(body["probabilities"]) == {"FIRE", "NO_FIRE"}
    assert abs(sum(body["probabilities"].values()) - 1) < 0.01
    assert body["modelVersion"] == "fire-cnn-test"
    assert body["analyzedAt"]


def test_accepts_png(client):
    response = client.post("/predict/fire-image",
                           files={"image": ("photo.png", picture(False, 3, fmt="PNG"), "image/png")})
    assert response.status_code == 200


def test_rejects_files_that_are_not_images(client):
    response = client.post("/predict/fire-image", files={"image": ("x.jpg", b"hello", "image/jpeg")})
    assert response.status_code == 400


def test_rejects_unsupported_format(client):
    buffer = io.BytesIO()
    Image.new("RGB", (20, 20)).save(buffer, "GIF")
    response = client.post("/predict/fire-image", files={"image": ("x.gif", buffer.getvalue(), "image/gif")})
    assert response.status_code == 400


def test_rejects_too_large_images(client, monkeypatch):
    monkeypatch.setenv("MAX_IMAGE_BYTES", "100")
    response = client.post("/predict/fire-image", files={"image": ("big.jpg", picture(True, 1), "image/jpeg")})
    assert response.status_code == 413


def test_requires_the_image_field(client):
    assert client.post("/predict/fire-image").status_code == 422


def test_model_info_shows_loaded_model(client):
    info = client.get("/model-info").json()
    assert info["loaded"] is True
    assert info["modelVersion"] == "fire-cnn-test"
    assert info["classes"] == ["FIRE", "NO_FIRE"]
    assert "testAccuracy" in info["metrics"]


def test_without_model_answers_503(tmp_path, monkeypatch):
    monkeypatch.setenv("FIRE_MODEL_PATH", str(tmp_path / "missing.pt"))
    with TestClient(app) as test_client:
        response = test_client.post("/predict/fire-image",
                                    files={"image": ("fire.jpg", picture(True, 1), "image/jpeg")})
        assert response.status_code == 503
        assert test_client.get("/model-info").json()["loaded"] is False
        assert test_client.get("/health").json() == {"status": "UP"}
