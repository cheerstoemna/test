package com.reverde.incident.client;

import java.time.Instant;

/** Fire Risk's LatestRiskAssessmentResponse. riskLevel: LOW, MODERATE, HIGH or VERY_HIGH. */
public record LatestRiskResponse(Long id, Long forestZoneId, String riskLevel, Integer riskScore, Instant assessedAt) {}
