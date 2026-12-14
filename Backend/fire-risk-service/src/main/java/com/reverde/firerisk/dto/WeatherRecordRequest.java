package com.reverde.firerisk.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Instant;

public record WeatherRecordRequest(
        @NotNull @Positive Long forestZoneId,
        @NotNull @DecimalMin("-100.00") @DecimalMax("100.00") BigDecimal temperatureCelsius,
        @NotNull @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal humidityPercent,
        @NotNull @DecimalMin("0.00") BigDecimal windSpeedKph,
        @NotNull @DecimalMin("0.00") BigDecimal rainfallMm,
        @NotNull Instant recordedAt) {}