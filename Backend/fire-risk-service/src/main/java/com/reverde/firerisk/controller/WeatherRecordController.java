package com.reverde.firerisk.controller;

import com.reverde.firerisk.dto.WeatherRecordRequest;
import com.reverde.firerisk.dto.WeatherRecordResponse;
import com.reverde.firerisk.service.WeatherRecordService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/weather-records")
public class WeatherRecordController {
    private final WeatherRecordService service;

    public WeatherRecordController(WeatherRecordService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WeatherRecordResponse create(@Valid @RequestBody WeatherRecordRequest request) {
        return service.create(request);
    }

    @GetMapping
    public List<WeatherRecordResponse> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    public WeatherRecordResponse get(@PathVariable Long id) {
        return service.get(id);
    }

    @PutMapping("/{id}")
    public WeatherRecordResponse update(@PathVariable Long id,
            @Valid @RequestBody WeatherRecordRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        service.delete(id);
    }
}