package com.reverde.firerisk.service;

import com.reverde.firerisk.client.AnalyticsClient;
import com.reverde.firerisk.client.AnalyticsPredictionRequest;
import com.reverde.firerisk.client.AnalyticsPredictionResponse;
import com.reverde.firerisk.client.ForestZoneDto;
import com.reverde.firerisk.dto.CalculatedRiskResponse;
import com.reverde.firerisk.dto.RiskAssessmentResponse;
import com.reverde.firerisk.entity.RiskAssessment;
import com.reverde.firerisk.entity.RiskLevel;
import com.reverde.firerisk.entity.RiskThreshold;
import com.reverde.firerisk.entity.WeatherRecord;
import com.reverde.firerisk.repository.RiskAssessmentRepository;
import com.reverde.firerisk.repository.RiskThresholdRepository;
import com.reverde.firerisk.repository.WeatherRecordRepository;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Builds a RiskAssessment from a stored WeatherRecord: asks analytics-service for the score (C17),
 * falls back to the local rules if it fails, and maps the score to a level with RiskThreshold.
 * Not transactional on purpose: no database transaction stays open during the remote call.
 */
@Service
public class RiskCalculationService {
    private static final Logger log = LoggerFactory.getLogger(RiskCalculationService.class);

    private final WeatherRecordRepository weatherRecords;
    private final RiskAssessmentRepository assessments;
    private final RiskThresholdRepository thresholds;
    private final ForestZoneLookupService forestZones;
    private final AnalyticsClient analytics;

    public RiskCalculationService(WeatherRecordRepository weatherRecords, RiskAssessmentRepository assessments,
                                  RiskThresholdRepository thresholds, ForestZoneLookupService forestZones, AnalyticsClient analytics) {
        this.weatherRecords = weatherRecords;
        this.assessments = assessments;
        this.thresholds = thresholds;
        this.forestZones = forestZones;
        this.analytics = analytics;
    }

    public CalculatedRiskResponse calculate(Long weatherRecordId) {
        WeatherRecord weather = weatherRecords.findById(weatherRecordId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Weather record not found"));
        Long zoneId = weather.getForestZoneId();
        if (zoneId == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Weather record has no forest zone");
        }

        // C16: coordinates are optional for the prediction, so only a missing zone (404) stops us.
        Double latitude = null;
        Double longitude = null;
        try {
            ForestZoneDto zone = forestZones.requireZone(zoneId);
            latitude = zone.latitude();
            longitude = zone.longitude();
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                throw exception;
            }
            log.warn("Forest zone {} not readable ({}); predicting without coordinates",
                    zoneId, exception.getReason());
        }

        double temperature = weather.getTemperatureCelsius().doubleValue();
        double humidity = weather.getHumidityPercent().doubleValue();
        double wind = weather.getWindSpeedKph().doubleValue();
        double rainfall = weather.getRainfallMm().doubleValue();

        int score;
        String source;
        String modelVersion;
        try {
            AnalyticsPredictionResponse prediction = analytics.predictFireRisk(new AnalyticsPredictionRequest(
                    zoneId, latitude, longitude, temperature, humidity, wind, rainfall, weather.getRecordedAt()));
            if (prediction == null || prediction.riskScore() == null
                    || prediction.riskScore() < 0 || prediction.riskScore() > 100) {
                throw new IllegalStateException("Invalid response from analytics-service");
            }
            score = prediction.riskScore();
            source = "ANALYTICS";
            modelVersion = prediction.modelVersion();
        } catch (RuntimeException exception) {
            log.warn("analytics-service unavailable or invalid ({}); using local rules", exception.toString());
            score = RuleBasedRiskCalculator.score(temperature, humidity, wind, rainfall);
            source = "RULES";
            modelVersion = RuleBasedRiskCalculator.MODEL_VERSION + "-local";
        }

        RiskAssessment assessment = new RiskAssessment();
        assessment.setForestZoneId(zoneId);
        assessment.setRiskScore(score);
        assessment.setRiskLevel(levelFor(score));
        assessment.setAssessedAt(Instant.now());
        assessment.setWeatherRecord(weather);
        RiskAssessment saved = assessments.save(assessment);

        return new CalculatedRiskResponse(new RiskAssessmentResponse(saved.getId(), saved.getForestZoneId(),
                saved.getRiskScore(), saved.getRiskLevel(), saved.getAssessedAt(), weather.getId()),
                source, modelVersion);
    }

    /** Fire Risk owns the thresholds: the configured RiskThreshold row wins over the default cut-offs. */
    private RiskLevel levelFor(int score) {
        for (RiskThreshold threshold : thresholds.findAll()) {
            if (score >= threshold.getMinimumScore() && score <= threshold.getMaximumScore()) {
                return threshold.getRiskLevel();
            }
        }
        return RuleBasedRiskCalculator.defaultLevel(score);
    }
}
