package com.reverde.firerisk.controller;

import com.reverde.firerisk.dto.LatestRiskAssessmentResponse;
import com.reverde.firerisk.entity.RiskLevel;
import com.reverde.firerisk.service.RiskAssessmentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(RiskAssessmentController.class)
@Import(FireRiskExceptionHandler.class)
class RiskAssessmentControllerTest {
    @Autowired
    MockMvc mockMvc;

    @MockBean
    RiskAssessmentService service;

    @Test
    void latestReturnsMostRecentAssessmentDto() throws Exception {
        when(service.getLatestForZone(7L)).thenReturn(new LatestRiskAssessmentResponse(
                12L, 7L, RiskLevel.HIGH, 76, Instant.parse("2026-12-12T10:15:30Z")));

        mockMvc.perform(get("/risk-assessments/latest").param("forestZoneId", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(12))
                .andExpect(jsonPath("$.forestZoneId").value(7))
                .andExpect(jsonPath("$.riskLevel").value("HIGH"))
                .andExpect(jsonPath("$.riskScore").value(76))
                .andExpect(jsonPath("$.assessedAt").value("2026-12-12T10:15:30Z"));
    }

    @Test
    void missingOrInvalidZoneIdReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/risk-assessments/latest"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/risk-assessments/latest").param("forestZoneId", "abc"))
                .andExpect(status().isBadRequest());

        when(service.getLatestForZone(0L)).thenThrow(
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "forestZoneId must be positive"));
        mockMvc.perform(get("/risk-assessments/latest").param("forestZoneId", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("forestZoneId must be positive"));
    }

    @Test
    void missingAssessmentReturnsNotFound() throws Exception {
        when(service.getLatestForZone(999L)).thenThrow(new ResponseStatusException(
                HttpStatus.NOT_FOUND, "No risk assessment found for forest zone 999"));

        mockMvc.perform(get("/risk-assessments/latest").param("forestZoneId", "999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("No risk assessment found for forest zone 999"));
    }
}