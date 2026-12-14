package com.reverde.firerisk.client;

import java.time.Instant;

/** Body of POST /predict/fire-risk on analytics-service (contract C17). */
public record AnalyticsPredictionRequest(Long forestZoneId, Double latitude, Double longitude,
                                         Double temperatureCelsius, Double humidityPercent, Double windSpeedKph, Double rainfallMm,
                                         Instant recordedAt) {}
