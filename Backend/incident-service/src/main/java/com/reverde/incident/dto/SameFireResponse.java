package com.reverde.incident.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record SameFireResponse(
        Long incidentId,
        @Schema(description = "Other incidents that probably describe the same fire; the officer decides")
        List<IncidentSummary> possibleSameFire,
        @Schema(description = "Largest distance between two reports of the group, in km") double maxSpreadKm,
        @Schema(description = "Incidents from the day before to the day after that were compared") int reportsCompared,
        double maxDistanceKm) {}
