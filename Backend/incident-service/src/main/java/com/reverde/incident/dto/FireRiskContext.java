package com.reverde.incident.dto;

import java.time.Instant;

/**
 * Fire risk of an incident's forest zone, from fire-risk-service. Never blocks incident work:
 * AVAILABLE, STALE (assessed more than 3 days before the fire), NO_ASSESSMENT (Fire Risk has none for the zone),
 * UNAVAILABLE (Fire Risk down or answered something unreadable).
 */
public record FireRiskContext(Long forestZoneId, Status status, String riskLevel, Integer riskScore,
                              Instant assessedAt, Long assessmentId, String message) {

    public enum Status { AVAILABLE, STALE, NO_ASSESSMENT, UNAVAILABLE }

    public boolean hasRisk() {
        return status == Status.AVAILABLE || status == Status.STALE;
    }
}
