package com.reverde.firerisk.service;

import com.reverde.firerisk.entity.RiskLevel;

/**
 * Local copy of analytics-service rules-v1 (risk_model.py). Used when Analytics is unavailable.
 * Keep both formulas identical: the parity table in the tests of both services guards this.
 */
public final class RuleBasedRiskCalculator {
    public static final String MODEL_VERSION = "rules-v1";

    private RuleBasedRiskCalculator() {}

    public static int score(double temperatureCelsius, double humidityPercent,
                            double windSpeedKph, double rainfallMm) {
        double heat = clamp((temperatureCelsius - 10.0) / 30.0) * 40.0;
        double dryness = clamp((70.0 - humidityPercent) / 60.0) * 35.0;
        double wind = clamp(windSpeedKph / 60.0) * 25.0;
        double rainDamping = 1.0 - clamp(rainfallMm / 20.0) * 0.9;
        long rounded = Math.round((heat + dryness + wind) * rainDamping);
        return (int) Math.max(0, Math.min(100, rounded));
    }

    /** Default cut-offs, used only when no RiskThreshold row matches the score. */
    public static RiskLevel defaultLevel(int score) {
        if (score < 30) return RiskLevel.LOW;
        if (score < 55) return RiskLevel.MODERATE;
        if (score < 75) return RiskLevel.HIGH;
        return RiskLevel.VERY_HIGH;
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
