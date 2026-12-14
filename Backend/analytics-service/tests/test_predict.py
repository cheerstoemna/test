import os

os.environ["EUREKA_ENABLED"] = "false"

import pytest
from fastapi.testclient import TestClient

import risk_model
from main import app

client = TestClient(app)

BASE = {"forestZoneId": 4, "latitude": 36.8, "longitude": 8.7, "temperatureCelsius": 38.5,
        "humidityPercent": 22.0, "windSpeedKph": 35.0, "rainfallMm": 0.0,
        "recordedAt": "2026-12-13T12:00:00Z"}


def post(**changes):
    return client.post("/predict/fire-risk", json={**BASE, **changes})


def test_hot_dry_windy_is_very_high():
    response = post()
    assert response.status_code == 200
    body = response.json()
    assert body == {"riskScore": 81, "riskLevel": "VERY_HIGH", "modelVersion": "rules-v1"}


def test_cool_wet_is_low():
    body = post(temperatureCelsius=8, humidityPercent=90, windSpeedKph=5, rainfallMm=12).json()
    assert body["riskScore"] == 1 and body["riskLevel"] == "LOW"


def test_rain_lowers_the_score():
    assert post(rainfallMm=15).json()["riskScore"] < post(rainfallMm=0).json()["riskScore"]


def test_coordinates_are_optional():
    payload = {k: v for k, v in BASE.items() if k not in ("latitude", "longitude")}
    assert client.post("/predict/fire-risk", json=payload).status_code == 200


@pytest.mark.parametrize("changes", [{"humidityPercent": 120}, {"windSpeedKph": -1},
                                     {"forestZoneId": 0}, {"recordedAt": "not-a-date"},
                                     {"temperatureCelsius": None}])
def test_invalid_input_is_422(changes):
    assert post(**changes).status_code == 422


def test_levels_match_cutoffs():
    assert [risk_model.level_for(s) for s in (0, 29, 30, 54, 55, 74, 75, 100)] == [
        "LOW", "LOW", "MODERATE", "MODERATE", "HIGH", "HIGH", "VERY_HIGH", "VERY_HIGH"]


# Parity table: the same inputs and scores are asserted in RuleBasedRiskCalculatorTest.java.
@pytest.mark.parametrize("t,h,w,r,expected", [
    (38.5, 22.0, 35.0, 0.0, 81), (8, 90, 5, 12, 1), (25, 45, 20, 0, 43),
    (40, 10, 60, 0, 100), (40, 10, 60, 20, 10), (15, 60, 10, 2, 15)])
def test_score_parity_table(t, h, w, r, expected):
    assert risk_model.predict_score(t, h, w, r) == expected
