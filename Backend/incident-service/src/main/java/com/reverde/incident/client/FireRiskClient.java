package com.reverde.incident.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Fire Risk (Emna) owns risk assessments; Eureka resolves the service name. Contract: newest assessment of a zone, 404 if none. */
@FeignClient(name = "fire-risk-service", contextId = "fireRiskClient")
public interface FireRiskClient {
    @GetMapping("/risk-assessments/latest")
    LatestRiskResponse latest(@RequestParam("forestZoneId") Long forestZoneId);
}
