package com.reverde.firerisk.dto;

/** source is ANALYTICS (prediction from analytics-service) or RULES (local fallback). */
public record CalculatedRiskResponse(RiskAssessmentResponse assessment, String source, String modelVersion) {}
