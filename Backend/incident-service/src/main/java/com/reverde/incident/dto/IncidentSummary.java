package com.reverde.incident.dto;

import com.reverde.incident.entity.FireIncident;
import com.reverde.incident.entity.IncidentStatus;
import java.time.LocalDate;

/** Small read contract used by Recovery and Biodiversity; coordinates let Biodiversity place the fire on its map. */
public record IncidentSummary(Long id, IncidentStatus status, Long forestZoneId,
                              LocalDate fireDate, Double latitude, Double longitude) {
    public static IncidentSummary from(FireIncident incident) {
        return new IncidentSummary(incident.getId(), incident.getStatus(), incident.getForestZoneId(),
                incident.getFireDate(), incident.getLatitude(), incident.getLongitude());
    }
}
