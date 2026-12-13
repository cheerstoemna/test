package com.reverde.firerisk.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record WeatherRecordResponse(Long id, Long forestZoneId, BigDecimal temperatureCelsius,
        BigDecimal humidityPercent, BigDecimal windSpeedKph, BigDecimal rainfallMm, Instant recordedAt) {}