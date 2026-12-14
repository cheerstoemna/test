package com.reverde.firerisk.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.reverde.firerisk.entity.RiskLevel;
import org.junit.jupiter.api.Test;

/** Same inputs and scores as test_score_parity_table in analytics-service/tests/test_predict.py. */
class RuleBasedRiskCalculatorTest {
    @Test
    void matchesAnalyticsParityTable() {
        assertEquals(81, RuleBasedRiskCalculator.score(38.5, 22.0, 35.0, 0.0));
        assertEquals(1, RuleBasedRiskCalculator.score(8, 90, 5, 12));
        assertEquals(43, RuleBasedRiskCalculator.score(25, 45, 20, 0));
        assertEquals(100, RuleBasedRiskCalculator.score(40, 10, 60, 0));
        assertEquals(10, RuleBasedRiskCalculator.score(40, 10, 60, 20));
        assertEquals(15, RuleBasedRiskCalculator.score(15, 60, 10, 2));
    }

    @Test
    void defaultLevelsMatchAnalyticsCutoffs() {
        assertEquals(RiskLevel.LOW, RuleBasedRiskCalculator.defaultLevel(29));
        assertEquals(RiskLevel.MODERATE, RuleBasedRiskCalculator.defaultLevel(30));
        assertEquals(RiskLevel.HIGH, RuleBasedRiskCalculator.defaultLevel(55));
        assertEquals(RiskLevel.VERY_HIGH, RuleBasedRiskCalculator.defaultLevel(75));
    }
}
