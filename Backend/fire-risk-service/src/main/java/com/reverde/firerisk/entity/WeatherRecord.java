package com.reverde.firerisk.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "weather_records")
public class WeatherRecord {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Nullable only for legacy rows awaiting an ID mapping.
    @Column(name = "forest_zone_id")
    private Long forestZoneId;

    @Column(nullable = false, precision = 6, scale = 2)
    private BigDecimal temperatureCelsius;

    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal humidityPercent;

    @Column(nullable = false, precision = 7, scale = 2)
    private BigDecimal windSpeedKph;

    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal rainfallMm;

    @Column(nullable = false)
    private Instant recordedAt;

    public WeatherRecord() {}

    public Long getId() { return id; }
    public Long getForestZoneId() { return forestZoneId; }
    public void setForestZoneId(Long forestZoneId) { this.forestZoneId = forestZoneId; }
    public BigDecimal getTemperatureCelsius() { return temperatureCelsius; }
    public void setTemperatureCelsius(BigDecimal temperatureCelsius) { this.temperatureCelsius = temperatureCelsius; }
    public BigDecimal getHumidityPercent() { return humidityPercent; }
    public void setHumidityPercent(BigDecimal humidityPercent) { this.humidityPercent = humidityPercent; }
    public BigDecimal getWindSpeedKph() { return windSpeedKph; }
    public void setWindSpeedKph(BigDecimal windSpeedKph) { this.windSpeedKph = windSpeedKph; }
    public BigDecimal getRainfallMm() { return rainfallMm; }
    public void setRainfallMm(BigDecimal rainfallMm) { this.rainfallMm = rainfallMm; }
    public Instant getRecordedAt() { return recordedAt; }
    public void setRecordedAt(Instant recordedAt) { this.recordedAt = recordedAt; }
}