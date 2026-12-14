package com.reverde.firerisk.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.reverde.firerisk.client.AnalyticsClient;
import com.reverde.firerisk.client.AnalyticsPredictionRequest;
import com.reverde.firerisk.client.AnalyticsPredictionResponse;
import com.reverde.firerisk.client.ForestZoneDto;
import com.reverde.firerisk.dto.CalculatedRiskResponse;
import com.reverde.firerisk.entity.RiskLevel;
import com.reverde.firerisk.entity.RiskAssessment;
import com.reverde.firerisk.entity.WeatherRecord;
import com.reverde.firerisk.repository.RiskAssessmentRepository;
import com.reverde.firerisk.repository.RiskThresholdRepository;
import com.reverde.firerisk.repository.WeatherRecordRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class RiskCalculationServiceTest {
    @Mock WeatherRecordRepository weatherRecords;
    @Mock RiskAssessmentRepository assessments;
    @Mock RiskThresholdRepository thresholds;
    @Mock ForestZoneLookupService forestZones;
    @Mock AnalyticsClient analytics;
    @InjectMocks RiskCalculationService service;

    private WeatherRecord weather() {
        WeatherRecord record = new WeatherRecord();
        record.setForestZoneId(4L);
        record.setTemperatureCelsius(new BigDecimal("38.50"));
        record.setHumidityPercent(new BigDecimal("22.00"));
        record.setWindSpeedKph(new BigDecimal("35.00"));
        record.setRainfallMm(new BigDecimal("0.00"));
        record.setRecordedAt(Instant.parse("2026-12-13T12:00:00Z"));
        return record;
    }

    @Test
    void usesAnalyticsPredictionWhenAvailable() {
        when(weatherRecords.findById(1L)).thenReturn(Optional.of(weather()));
        when(forestZones.requireZone(4L)).thenReturn(new ForestZoneDto(4L, "North Ridge", "Jendouba", 36.8, 8.7));
        when(analytics.predictFireRisk(any(AnalyticsPredictionRequest.class)))
                .thenReturn(new AnalyticsPredictionResponse(73, RiskLevel.HIGH, "rules-v1"));
        when(thresholds.findAll()).thenReturn(List.of());
        when(assessments.save(any(RiskAssessment.class))).thenAnswer(call -> call.getArgument(0));

        CalculatedRiskResponse result = service.calculate(1L);

        assertEquals("ANALYTICS", result.source());
        assertEquals(73, result.assessment().riskScore());
        assertEquals(RiskLevel.HIGH, result.assessment().riskLevel());
        assertEquals(4L, result.assessment().forestZoneId());
    }

    @Test
    void fallsBackToLocalRulesWhenAnalyticsFails() {
        when(weatherRecords.findById(1L)).thenReturn(Optional.of(weather()));
        when(forestZones.requireZone(4L)).thenReturn(new ForestZoneDto(4L, "North Ridge", "Jendouba", 36.8, 8.7));
        when(analytics.predictFireRisk(any(AnalyticsPredictionRequest.class)))
                .thenThrow(new IllegalStateException("analytics down"));
        when(thresholds.findAll()).thenReturn(List.of());
        when(assessments.save(any(RiskAssessment.class))).thenAnswer(call -> call.getArgument(0));

        CalculatedRiskResponse result = service.calculate(1L);

        assertEquals("RULES", result.source());
        assertEquals(81, result.assessment().riskScore());
        assertEquals(RiskLevel.VERY_HIGH, result.assessment().riskLevel());
    }

    @Test
    void stillCalculatesWhenBiodiversityIsDown() {
        when(weatherRecords.findById(1L)).thenReturn(Optional.of(weather()));
        when(forestZones.requireZone(4L)).thenThrow(
                new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Forest biodiversity service unavailable"));
        when(analytics.predictFireRisk(any(AnalyticsPredictionRequest.class)))
                .thenReturn(new AnalyticsPredictionResponse(40, RiskLevel.MODERATE, "rules-v1"));
        when(thresholds.findAll()).thenReturn(List.of());
        when(assessments.save(any(RiskAssessment.class))).thenAnswer(call -> call.getArgument(0));

        assertEquals("ANALYTICS", service.calculate(1L).source());
    }

    @Test
    void unknownForestZoneStopsTheCalculation() {
        when(weatherRecords.findById(1L)).thenReturn(Optional.of(weather()));
        when(forestZones.requireZone(4L)).thenThrow(
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Forest zone not found"));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () -> service.calculate(1L));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
        verifyNoInteractions(analytics);
        verify(assessments, never()).save(any(RiskAssessment.class));
    }

    @Test
    void unknownWeatherRecordIs404() {
        when(weatherRecords.findById(9L)).thenReturn(Optional.empty());

        ResponseStatusException exception = assertThrows(ResponseStatusException.class, () -> service.calculate(9L));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
        verifyNoInteractions(analytics);
    }
}
