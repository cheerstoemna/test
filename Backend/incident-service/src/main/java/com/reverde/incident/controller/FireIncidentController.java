
package com.reverde.incident.controller;

import com.reverde.incident.dto.FireIncidentRequest;
import com.reverde.incident.dto.IncidentStatusRequest;
import com.reverde.incident.entity.FireIncident;
import com.reverde.incident.entity.IncidentStatus;
import com.reverde.incident.entity.DamageAssessment;
import com.reverde.incident.service.FireIncidentService;
import com.reverde.incident.service.DamageAssessmentService;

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

    public FireIncidentController(
            FireIncidentService fireIncidentService,
            DamageAssessmentService damageAssessmentService) {

        this.fireIncidentService = fireIncidentService;
        this.damageAssessmentService = damageAssessmentService;
    }

    // CREATE
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Report a new fire incident", description = "Validates forestZoneId with forest-biodiversity-service through OpenFeign/Eureka before saving. Unknown zone: 404; dependency unavailable: 503. New incidents start as REPORTED.")
    public FireIncident createIncident(
            @Valid @RequestBody FireIncidentRequest request) {

        return fireIncidentService.createIncident(request);
    }

    // READ ALL
    @GetMapping
    @Operation(summary = "List fire incidents", description = "Optionally filter by forestZoneId and status.")
    public List<FireIncident> getAllIncidents(@RequestParam(required = false) Long forestZoneId,
                                             @RequestParam(required = false) IncidentStatus status) {

        return fireIncidentService.getIncidents(forestZoneId, status);
    }

    // READ BY ID
    @GetMapping("/{id}")
    @Operation(summary = "Retrieve a fire incident by ID")
    public FireIncident getIncidentById(
            @PathVariable Long id) {

        return fireIncidentService.getIncidentById(id);
    }

    // UPDATE
    @PutMapping("/{id}")
    @Operation(summary = "Update a fire incident", description = "A changed forestZoneId is validated with forest-biodiversity-service before saving; unchanged zones do not trigger a remote call.")
    public FireIncident updateIncident(
            @PathVariable Long id,
            @Valid @RequestBody FireIncidentRequest request) {

        return fireIncidentService.updateIncident(id, request);
    }

    // DELETE
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a fire incident")
    public void deleteIncident(@PathVariable Long id) {

        fireIncidentService.deleteIncident(id);
    }

    // UPDATE STATUS
    @PatchMapping("/{id}/status")
    @Operation(summary = "Update fire incident status")
    public FireIncident updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody IncidentStatusRequest request) {

        return fireIncidentService.updateStatus(
                id, request.status()
        );
    }
}
