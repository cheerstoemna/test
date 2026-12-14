
package com.reverde.incident.controller;

import com.reverde.incident.dto.FireIncidentRequest;
import com.reverde.incident.dto.IncidentStatusRequest;
import com.reverde.incident.entity.FireIncident;
import com.reverde.incident.entity.IncidentStatus;
import com.reverde.incident.entity.DamageAssessment;
import com.reverde.incident.service.FireIncidentService;
import com.reverde.incident.service.DamageAssessmentService;
import com.reverde.incident.service.IncidentHistory;
import com.reverde.incident.entity.IncidentEvent;
import com.reverde.incident.entity.IncidentEventType;
import com.reverde.incident.dto.FireRiskContext;
import com.reverde.incident.service.FireRiskLookup;
import com.reverde.incident.security.Caller;
import com.reverde.incident.security.IncidentAccess;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/fire-incidents")
@Tag(name = "Fire Incidents",
        description = "Manage reported forest fire incidents")
public class FireIncidentController {

    private final FireIncidentService fireIncidentService;
    private final DamageAssessmentService damageAssessmentService;
    private final IncidentAccess access;
    private final IncidentHistory history;
    private final FireRiskLookup fireRisk;

    public FireIncidentController(
            FireIncidentService fireIncidentService,
            DamageAssessmentService damageAssessmentService,
            IncidentAccess access,
            IncidentHistory history,
            FireRiskLookup fireRisk) {

        this.fireIncidentService = fireIncidentService;
        this.damageAssessmentService = damageAssessmentService;
        this.access = access;
        this.history = history;
        this.fireRisk = fireRisk;
    }

    // CREATE
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Report a new fire incident", description = "Any logged-in user. The reporter is recorded (reportedBy, reporterName). Validates forestZoneId with forest-biodiversity-service through OpenFeign/Eureka before saving. Unknown zone: 404; dependency unavailable: 503. New incidents start as REPORTED.")
    public FireIncident createIncident(
            @Valid @RequestBody FireIncidentRequest request) {

        return fireIncidentService.createIncident(request);
    }

    // READ ALL
    @GetMapping
    @Operation(summary = "List fire incidents", description = "Optionally filter by forestZoneId and status. A REPORTER only gets their own reports.")
    public List<FireIncident> getAllIncidents(@RequestParam(required = false) Long forestZoneId,
                                             @RequestParam(required = false) IncidentStatus status) {

        return fireIncidentService.getIncidents(forestZoneId, status);
    }

    // READ BY ID
    @GetMapping("/{id}")
    @Operation(summary = "Retrieve a fire incident by ID", description = "A REPORTER can only open their own reports (403).")
    public FireIncident getIncidentById(
            @PathVariable Long id) {

        return access.requireView(fireIncidentService.getIncidentById(id));
    }

    // HISTORY
    @GetMapping("/{id}/history")
    @Operation(summary = "History of a fire incident", description = "Who reported, edited, verified or closed it, added photos or assessments, and when; oldest first. Same access as the incident itself: a REPORTER only for their own reports (403). Incidents reported before the history existed start with their first later change.")
    public List<IncidentEvent> getHistory(@PathVariable Long id) {

        access.requireView(fireIncidentService.getIncidentById(id));
        List<IncidentEvent> events = history.of(id);
        // The fire risk is a decision tool for officers.
        return Caller.current().isReporter()
                ? events.stream().filter(e -> e.getType() != IncidentEventType.FIRE_RISK_AT_REPORT).toList()
                : events;
    }

    // FIRE RISK (from fire-risk-service)
    @GetMapping("/{id}/fire-risk")
    @Operation(summary = "Fire risk of the incident's forest zone", description = "OFFICER or ADMIN. Newest assessment from fire-risk-service (GET /risk-assessments/latest), judged against the fire date: AVAILABLE, STALE (assessed more than 3 days before the fire), NO_ASSESSMENT or UNAVAILABLE. Always 200: Fire Risk being down never blocks incident work.")
    public FireRiskContext getFireRisk(@PathVariable Long id) {

        access.requireReviewer("see the fire risk");
        FireIncident incident = fireIncidentService.getIncidentById(id);
        return fireRisk.forZone(incident.getForestZoneId(), incident.getFireDate());
    }

    @GetMapping("/fire-risk")
    @Operation(summary = "Current fire risk of several forest zones", description = "OFFICER or ADMIN. For the incident list: one entry per zone (at most 100), judged against today. Cached a few minutes per zone.")
    public List<FireRiskContext> getZoneRisks(@RequestParam List<Long> forestZoneIds) {

        access.requireReviewer("see the fire risk");
        List<Long> zones = forestZoneIds.stream().filter(z -> z != null && z > 0).distinct().toList();
        if (zones.size() > 100) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST, "At most 100 forest zones at a time.");
        }
        return zones.stream().map(zone -> fireRisk.forZone(zone, null)).toList();
    }

    // UPDATE
    @PutMapping("/{id}")
    @Operation(summary = "Update a fire incident", description = "Officers; a REPORTER only their own report while it is REPORTED. A changed forestZoneId is validated with forest-biodiversity-service before saving; unchanged zones do not trigger a remote call.")
    public FireIncident updateIncident(
            @PathVariable Long id,
            @Valid @RequestBody FireIncidentRequest request) {

        access.requireEdit(fireIncidentService.getIncidentById(id));
        return fireIncidentService.updateIncident(id, request);
    }

    // DELETE
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a fire incident", description = "OFFICER or ADMIN only.")
    public void deleteIncident(@PathVariable Long id) {

        access.requireReviewer("delete an incident");
        fireIncidentService.deleteIncident(id);
    }

    // UPDATE STATUS
    @PatchMapping("/{id}/status")
    @Operation(summary = "Update fire incident status", description = "OFFICER or ADMIN only.")
    public FireIncident updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody IncidentStatusRequest request) {

        access.requireReviewer("verify or close an incident");
        return fireIncidentService.updateStatus(
                id, request.status()
        );
    }
}
