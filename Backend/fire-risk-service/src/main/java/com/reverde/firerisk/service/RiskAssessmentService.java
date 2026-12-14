package com.reverde.firerisk.service;

import com.reverde.firerisk.dto.LatestRiskAssessmentResponse;
import com.reverde.firerisk.dto.RiskAssessmentRequest;
import com.reverde.firerisk.dto.RiskAssessmentResponse;
import com.reverde.firerisk.entity.RiskAssessment;
import com.reverde.firerisk.entity.WeatherRecord;
import com.reverde.firerisk.repository.RiskAssessmentRepository;
import com.reverde.firerisk.repository.WeatherRecordRepository;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class RiskAssessmentService {
    private final RiskAssessmentRepository repository;
    private final WeatherRecordRepository weatherRecords;
    private final ForestZoneLookupService forestZones;

    public RiskAssessmentService(RiskAssessmentRepository repository,
            WeatherRecordRepository weatherRecords, ForestZoneLookupService forestZones) {
        this.repository = repository;
        this.weatherRecords = weatherRecords;
        this.forestZones = forestZones;
    }

    public RiskAssessmentResponse create(RiskAssessmentRequest request) {
        forestZones.requireZone(request.forestZoneId());
        return toResponse(repository.save(apply(new RiskAssessment(), request)));
    }

    public RiskAssessmentResponse update(Long id, RiskAssessmentRequest request) {
        RiskAssessment assessment = findEntity(id);
        if (!Objects.equals(assessment.getForestZoneId(), request.forestZoneId())) {
            forestZones.requireZone(request.forestZoneId());
        }
        return toResponse(repository.save(apply(assessment, request)));
    }

    @Transactional(readOnly = true)
    public List<RiskAssessmentResponse> list() {
        return repository.findAll().stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public RiskAssessmentResponse get(Long id) {
        return toResponse(findEntity(id));
    }

    @Transactional(readOnly = true)
    public LatestRiskAssessmentResponse getLatestForZone(Long forestZoneId) {
        if (forestZoneId == null || forestZoneId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "forestZoneId must be positive");
        }
        RiskAssessment assessment = repository
                .findFirstByForestZoneIdOrderByAssessedAtDescIdDesc(forestZoneId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No risk assessment found for forest zone " + forestZoneId));
        return new LatestRiskAssessmentResponse(assessment.getId(), assessment.getForestZoneId(),
                assessment.getRiskLevel(), assessment.getRiskScore(), assessment.getAssessedAt());
    }

    public void delete(Long id) {
        repository.delete(findEntity(id));
    }

    private RiskAssessment findEntity(Long id) {
        return repository.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Risk assessment not found"));
    }

    private RiskAssessment apply(RiskAssessment entity, RiskAssessmentRequest request) {
        entity.setForestZoneId(request.forestZoneId());
        entity.setRiskScore(request.riskScore());
        entity.setRiskLevel(request.riskLevel());
        entity.setAssessedAt(request.assessedAt());
        WeatherRecord weather = request.weatherRecordId() == null ? null : weatherRecords.findById(request.weatherRecordId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Weather record not found"));
        entity.setWeatherRecord(weather);
        return entity;
    }

    private RiskAssessmentResponse toResponse(RiskAssessment entity) {
        return new RiskAssessmentResponse(entity.getId(), entity.getForestZoneId(), entity.getRiskScore(),
                entity.getRiskLevel(), entity.getAssessedAt(),
                entity.getWeatherRecord() == null ? null : entity.getWeatherRecord().getId());
    }
}