"""Fire-risk scoring used by POST /predict/fire-risk.

rules-v1 is a transparent rule-based model. fire-risk-service keeps an identical copy
(RuleBasedRiskCalculator.java) as its fallback when this service is unavailable, so
keep both formulas in sync. A trained model can replace predict_score() later.
"""
MODEL_VERSION = "rules-v1"


def _clamp(value: float) -> float:
    return max(0.0, min(1.0, value))


def predict_score(temperature_celsius: float, humidity_percent: float,
                  wind_speed_kph: float, rainfall_mm: float) -> int:
    heat = _clamp((temperature_celsius - 10.0) / 30.0) * 40.0       # 10 C -> 0, 40 C -> 40
    dryness = _clamp((70.0 - humidity_percent) / 60.0) * 35.0       # 70 % -> 0, 10 % -> 35
    wind = _clamp(wind_speed_kph / 60.0) * 25.0                     # 60 km/h -> 25
    rain_damping = 1.0 - _clamp(rainfall_mm / 20.0) * 0.9           # 20 mm -> x0.1
    score = (heat + dryness + wind) * rain_damping
    return int(max(0, min(100, round_half_up(score))))


def round_half_up(value: float) -> int:
    # Same rounding as Java Math.round, so both implementations return identical scores.
    return int(value + 0.5) if value >= 0 else -int(-value + 0.5)


def level_for(score: int) -> str:
    if score < 30:
        return "LOW"
    if score < 55:
        return "MODERATE"
    if score < 75:
        return "HIGH"
    return "VERY_HIGH"
