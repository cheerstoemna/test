package com.reverde.firerisk.client;

import com.reverde.firerisk.entity.RiskLevel;

public record AnalyticsPredictionResponse(Integer riskScore, RiskLevel riskLevel, String modelVersion) {}
