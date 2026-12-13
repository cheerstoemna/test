package com.reverde.firerisk.service;

import com.reverde.firerisk.dto.WeatherRecordRequest;
import com.reverde.firerisk.dto.WeatherRecordResponse;
import com.reverde.firerisk.entity.WeatherRecord;
import com.reverde.firerisk.repository.WeatherRecordRepository;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class WeatherRecordService {
    private final WeatherRecordRepository repository;
    private final ForestZoneLookupService forestZones;

    public WeatherRecordService(WeatherRecordRepository repository, ForestZoneLookupService forestZones) {
        this.repository = repository;
        this.forestZones = forestZones;
    }

    public WeatherRecordResponse create(WeatherRecordRequest request) {
        forestZones.requireZone(request.forestZoneId());
        return toResponse(repository.save(apply(new WeatherRecord(), request)));
    }

    public WeatherRecordResponse update(Long id, WeatherRecordRequest request) {
        WeatherRecord record = findEntity(id);
        if (!Objects.equals(record.getForestZoneId(), request.forestZoneId())) {
            forestZones.requireZone(request.forestZoneId());
        }
        return toResponse(repository.save(apply(record, request)));
    }

    @Transactional(readOnly = true)
    public List<WeatherRecordResponse> list() {
        return repository.findAll().stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public WeatherRecordResponse get(Long id) {
        return toResponse(findEntity(id));
    }

    public void delete(Long id) {
        repository.delete(findEntity(id));
    }

    private WeatherRecord findEntity(Long id) {
        return repository.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Weather record not found"));
    }

    private WeatherRecord apply(WeatherRecord entity, WeatherRecordRequest request) {
        // The caller has already validated on create or when the zone ID changed.
        // Zone coordinates are not consumed by any current Fire Risk fields.
        entity.setForestZoneId(request.forestZoneId());
        entity.setTemperatureCelsius(request.temperatureCelsius());
        entity.setHumidityPercent(request.humidityPercent());
        entity.setWindSpeedKph(request.windSpeedKph());
        entity.setRainfallMm(request.rainfallMm());
        entity.setRecordedAt(request.recordedAt());
        return entity;
    }

    private WeatherRecordResponse toResponse(WeatherRecord entity) {
        return new WeatherRecordResponse(entity.getId(), entity.getForestZoneId(), entity.getTemperatureCelsius(),
                entity.getHumidityPercent(), entity.getWindSpeedKph(), entity.getRainfallMm(), entity.getRecordedAt());
    }
}