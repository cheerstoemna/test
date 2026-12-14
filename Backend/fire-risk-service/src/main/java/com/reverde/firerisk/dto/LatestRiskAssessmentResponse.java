package com.reverde.firerisk.dto;

import com.reverde.firerisk.entity.RiskLevel;
import java.time.Instant;

public record LatestRiskAssessmentResponse(Long id, Long forestZoneId, RiskLevel riskLevel,
        Integer riskScore, Instant assessedAt) {}