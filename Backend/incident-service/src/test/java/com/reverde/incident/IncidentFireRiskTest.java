package com.reverde.incident;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reverde.incident.client.FireRiskClient;
import com.reverde.incident.client.ForestClient;
import com.reverde.incident.client.ForestZoneResponse;
import com.reverde.incident.client.LatestRiskResponse;
import com.reverde.incident.dto.FireRiskContext;
import com.reverde.incident.service.FireRiskLookup;
import feign.FeignException;
import feign.Request;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Fire risk from fire-risk-service: shown to officers, recorded at report time, never blocking. */
@SpringBootTest(properties = "eureka.client.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class IncidentFireRiskTest {
    @MockBean ForestClient forests;
    @MockBean FireRiskClient fireRisk;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private static final Instant ASSESSED = Instant.parse("2026-11-01T09:00:00Z");

    @BeforeEach
    void zones() {
        when(forests.getZone(anyLong())).thenAnswer(call ->
            new ForestZoneResponse(call.getArgument(0), "Test forest", "Test", 36.8, 8.7));
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, long id, String role) {
        return request.header("X-User-Id", id).header("X-User-Name", role.equals("OFFICER") ? "Amine" : "Sami")
                .header("X-User-Role", role);
    }

    private static FeignException httpError(int code) {
        Request request = Request.create(Request.HttpMethod.GET, "/risk-assessments/latest", Map.of(), null,
                StandardCharsets.UTF_8, null);
        return FeignException.errorStatus("latest", feign.Response.builder().status(code).reason("x")
                .request(request).headers(Map.of()).build());
    }

    private long report(long zone, String date) throws Exception {
        String body = mvc.perform(as(post("/fire-incidents"), 10, "REPORTER").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"forestZoneId\":" + zone + ",\"fireDate\":\"" + date + "\",\"latitude\":36.8,\"longitude\":8.7}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("id").asLong();
    }

    @Test void officersSeeTheZoneRiskAndTheRiskAtReportTime() throws Exception {
        when(fireRisk.latest(11L)).thenReturn(new LatestRiskResponse(3L, 11L, "VERY_HIGH", 83, ASSESSED));
        long id = report(11, "2026-11-02");

        mvc.perform(as(get("/fire-incidents/" + id + "/fire-risk"), 20, "OFFICER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.riskLevel").value("VERY_HIGH"))
                .andExpect(jsonPath("$.riskScore").value(83))
                .andExpect(jsonPath("$.assessmentId").value(3));
        mvc.perform(as(get("/fire-incidents/" + id + "/history"), 20, "OFFICER"))
                .andExpect(jsonPath("$[1].type").value("FIRE_RISK_AT_REPORT"))
                .andExpect(jsonPath("$[1].details", org.hamcrest.Matchers.startsWith("VERY_HIGH (83/100)")));
    }

    @Test void reportersSeeNeitherTheRiskNorItsHistoryLine() throws Exception {
        when(fireRisk.latest(12L)).thenReturn(new LatestRiskResponse(4L, 12L, "HIGH", 70, ASSESSED));
        long id = report(12, "2026-11-02");
        mvc.perform(as(get("/fire-incidents/" + id + "/fire-risk"), 10, "REPORTER")).andExpect(status().isForbidden());
        mvc.perform(as(get("/fire-incidents/fire-risk?forestZoneIds=12"), 10, "REPORTER")).andExpect(status().isForbidden());
        mvc.perform(as(get("/fire-incidents/" + id + "/history"), 10, "REPORTER"))
                .andExpect(jsonPath("$[*].type", not(hasItem("FIRE_RISK_AT_REPORT"))));
    }

    @Test void fireRiskBeingDownNeverBlocksAReport() throws Exception {
        when(fireRisk.latest(13L)).thenThrow(new RuntimeException("Load balancer does not contain an instance"));
        long id = report(13, "2026-11-02");
        mvc.perform(as(get("/fire-incidents/" + id + "/fire-risk"), 20, "OFFICER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNAVAILABLE"));
        mvc.perform(as(get("/fire-incidents/" + id + "/history"), 20, "OFFICER"))
                .andExpect(jsonPath("$[1].details").value("Fire risk is unavailable right now."));
    }

    @Test void severalZonesAtOnceForTheList() throws Exception {
        when(fireRisk.latest(14L)).thenReturn(new LatestRiskResponse(5L, 14L, "LOW", 12, Instant.now()));
        when(fireRisk.latest(15L)).thenThrow(httpError(404));
        mvc.perform(as(get("/fire-incidents/fire-risk?forestZoneIds=14,15,14"), 20, "OFFICER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].status").value("AVAILABLE"))
                .andExpect(jsonPath("$[1].status").value("NO_ASSESSMENT"));
    }

    @Test void oldAssessmentsAreStaleInvalidOnesUnavailableAndAnswersAreCached() {
        FireRiskClient client = mock(FireRiskClient.class);
        FireRiskLookup lookup = new FireRiskLookup(client);
        when(client.latest(1L)).thenReturn(new LatestRiskResponse(1L, 1L, "HIGH", 70, ASSESSED));
        when(client.latest(2L)).thenReturn(new LatestRiskResponse(2L, 99L, "HIGH", 70, ASSESSED)); // wrong zone
        when(client.latest(3L)).thenReturn(new LatestRiskResponse(3L, 3L, "EXTREME", 70, ASSESSED)); // unknown level

        assertThat(lookup.forZone(1L, LocalDate.parse("2026-11-03")).status()).isEqualTo(FireRiskContext.Status.AVAILABLE);
        assertThat(lookup.forZone(1L, LocalDate.parse("2026-11-20")).status()).isEqualTo(FireRiskContext.Status.STALE);
        assertThat(lookup.forZone(2L, null).status()).isEqualTo(FireRiskContext.Status.UNAVAILABLE);
        assertThat(lookup.forZone(3L, null).status()).isEqualTo(FireRiskContext.Status.UNAVAILABLE);
        verify(client, times(1)).latest(1L); // second lookup of zone 1 came from the cache
    }
}
