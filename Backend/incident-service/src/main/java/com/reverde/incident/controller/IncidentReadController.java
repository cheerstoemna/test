package com.reverde.incident.controller;

import com.reverde.incident.dto.IncidentSummary;
import com.reverde.incident.entity.DamageAssessment;
import com.reverde.incident.entity.IncidentStatus;
import com.reverde.incident.service.DamageAssessmentService;
import com.reverde.incident.service.FireIncidentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/incidents")
@Tag(name = "Incident integration", description = "Read-only contracts for other microservices.")
public class IncidentReadController {
    private final FireIncidentService incidents;
    private final DamageAssessmentService assessments;
    private final com.reverde.incident.service.IncidentContextService context;

    public IncidentReadController(FireIncidentService incidents, DamageAssessmentService assessments,
                                  com.reverde.incident.service.IncidentContextService context) {
        this.incidents = incidents;
        this.assessments = assessments;
        this.context = context;
    }

    /** For other microservices (no user headers) and officers; reporters use /fire-incidents. */
    private void requireReviewer() {
        if (!com.reverde.incident.security.Caller.current().canReview()) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,
                    "Only an officer or another service can use the integration API.");
        }
    }

    @GetMapping("/{incidentId}")
    @Operation(summary = "Read incident identity, status and forest zone", description = "Does not call another service.")
    public IncidentSummary get(@PathVariable Long incidentId) {
        requireReviewer();
        return IncidentSummary.from(incidents.getIncidentById(incidentId));
    }

    @GetMapping
    @Operation(summary = "List incident summaries", description = "Optional forestZoneId and status filters; no remote lookups.")
    public List<IncidentSummary> list(@RequestParam(required = false) Long forestZoneId,
                                      @RequestParam(required = false) IncidentStatus status) {
        requireReviewer();
        return incidents.getIncidents(forestZoneId, status).stream().map(IncidentSummary::from).toList();
    }

    @GetMapping("/{incidentId}/damage-assessments")
    @Operation(summary = "Read an incident's damage assessments")
    public List<DamageAssessment> assessments(@PathVariable Long incidentId) {
        requireReviewer();
        return assessments.getAssessmentsByIncidentId(incidentId);
    }

    @GetMapping("/{incidentId}/context")
    @Operation(summary = "Read incident context for Recovery", description = "Includes the current forest-zone name from Biodiversity and the fire date/coordinates from Incident. Calls Biodiversity; may return 404, 502 or 503. The basic summary endpoint remains local.")
    public com.reverde.incident.dto.IncidentContext context(@PathVariable Long incidentId) {
        requireReviewer();
        return context.get(incidentId);
    }
}
