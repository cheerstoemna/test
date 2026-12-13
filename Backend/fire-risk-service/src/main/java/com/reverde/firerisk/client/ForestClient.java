package com.reverde.firerisk.client;

import com.reverde.fireriskfeignconfig.ForestClientConfiguration;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "forest-biodiversity-service", configuration = ForestClientConfiguration.class)
public interface ForestClient {
    @GetMapping("/api/forest-zones/{id}")
    ForestZoneDto getZone(@PathVariable("id") Long id);
}