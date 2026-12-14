package com.reverde.firerisk.controller;

import com.reverde.firerisk.dto.LatestRiskAssessmentResponse;
import com.reverde.firerisk.dto.RiskAssessmentRequest;
import com.reverde.firerisk.dto.RiskAssessmentResponse;
import com.reverde.firerisk.service.RiskAssessmentService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/risk-assessments")
public class RiskAssessmentController {
    private final RiskAssessmentService service;

    public RiskAssessmentController(RiskAssessmentService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RiskAssessmentResponse create(@Valid @RequestBody RiskAssessmentRequest request) {
        return service.create(request);
    }

    @GetMapping
    public List<RiskAssessmentResponse> list() {
        return service.list();
    }

    @GetMapping("/latest")
    public LatestRiskAssessmentResponse latest(@RequestParam Long forestZoneId) {
        return service.getLatestForZone(forestZoneId);
    }

    @GetMapping("/{id}")
    public RiskAssessmentResponse get(@PathVariable Long id) {
        return service.get(id);
    }

    @PutMapping("/{id}")
    public RiskAssessmentResponse update(@PathVariable Long id,
            @Valid @RequestBody RiskAssessmentRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        service.delete(id);
    }
}