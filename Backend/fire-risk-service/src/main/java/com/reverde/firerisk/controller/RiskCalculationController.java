package com.reverde.firerisk.controller;

import com.reverde.firerisk.dto.CalculateRiskRequest;
import com.reverde.firerisk.dto.CalculatedRiskResponse;
import com.reverde.firerisk.service.RiskCalculationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/risk-assessments/calculate")
public class RiskCalculationController {
    private final RiskCalculationService service;

    public RiskCalculationController(RiskCalculationService service) {
        this.service = service;
    }

    /** Creates a RiskAssessment for a stored WeatherRecord using Analytics (or the local fallback). */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CalculatedRiskResponse calculate(@Valid @RequestBody CalculateRiskRequest request) {
        return service.calculate(request.weatherRecordId());
    }
}
