package com.reverde.firerisk.dto;

import com.reverde.firerisk.entity.RiskLevel;
import java.time.Instant;

public record RiskAssessmentResponse(Long id, Long forestZoneId, Integer riskScore, RiskLevel riskLevel,
        Instant assessedAt, Long weatherRecordId) {}