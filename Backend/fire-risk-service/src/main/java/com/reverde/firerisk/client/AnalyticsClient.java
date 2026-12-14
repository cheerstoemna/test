package com.reverde.firerisk.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "analytics-service")
public interface AnalyticsClient {
    @PostMapping("/predict/fire-risk")
    AnalyticsPredictionResponse predictFireRisk(@RequestBody AnalyticsPredictionRequest request);
}
