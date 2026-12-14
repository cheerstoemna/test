package com.reverde.incident;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Every change to an incident leaves a history line with who did it. */
@SpringBootTest(properties = "eureka.client.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class IncidentHistoryTest {
    @org.springframework.boot.test.mock.mockito.MockBean
    com.reverde.incident.client.ForestClient forests;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private static final String INCIDENT = "{\"forestZoneId\":1,\"fireDate\":\"2026-11-01\",\"latitude\":36.8,\"longitude\":8.7}";

    @BeforeEach
    void existingZones() {
        org.mockito.Mockito.when(forests.getZone(org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call ->
            new com.reverde.incident.client.ForestZoneResponse(call.getArgument(0), "Test forest", "Test", 36.8, 8.7));
    }

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, long id, String name, String role) {
        return request.header("X-User-Id", id).header("X-User-Name", name).header("X-User-Role", role);
    }

    private long report() throws Exception {
        String body = mvc.perform(as(post("/fire-incidents"), 10, "Sami", "REPORTER")
                        .contentType(MediaType.APPLICATION_JSON).content(INCIDENT))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("id").asLong();
    }

    @Test void reportEditVerifyAndAssessmentAreRecordedInOrderWithTheirAuthor() throws Exception {
        long id = report();
        mvc.perform(as(put("/fire-incidents/" + id), 10, "Sami", "REPORTER").contentType(MediaType.APPLICATION_JSON)
                .content("{\"forestZoneId\":1,\"fireDate\":\"2026-11-02\",\"latitude\":36.8,\"longitude\":8.7}"))
                .andExpect(status().isOk());
        // Saving without any change adds nothing.
        mvc.perform(as(put("/fire-incidents/" + id), 10, "Sami", "REPORTER").contentType(MediaType.APPLICATION_JSON)
                .content("{\"forestZoneId\":1,\"fireDate\":\"2026-11-02\",\"latitude\":36.8,\"longitude\":8.7}"))
                .andExpect(status().isOk());
        mvc.perform(as(patch("/fire-incidents/" + id + "/status"), 20, "Officer Amine", "OFFICER")
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"VERIFIED\"}")).andExpect(status().isOk());
        mvc.perform(as(post("/damage-assessments"), 20, "Officer Amine", "OFFICER").contentType(MediaType.APPLICATION_JSON)
                .content("{\"incidentId\":" + id + ",\"burnedAreaHa\":12.5,\"severity\":\"HIGH\",\"notes\":\"\"}"))
                .andExpect(status().isCreated());

        mvc.perform(as(get("/fire-incidents/" + id + "/history"), 10, "Sami", "REPORTER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[*].type", contains("REPORTED", "EDITED", "VERIFIED", "ASSESSMENT_ADDED")))
                .andExpect(jsonPath("$[0].actorName").value("Sami"))
                .andExpect(jsonPath("$[0].actorRole").value("REPORTER"))
                .andExpect(jsonPath("$[1].details").value("Fire date 2026-11-01 → 2026-11-02"))
                .andExpect(jsonPath("$[2].actorName").value("Officer Amine"))
                .andExpect(jsonPath("$[2].actorId").value(20))
                .andExpect(jsonPath("$[2].details").value("REPORTED → VERIFIED"))
                .andExpect(jsonPath("$[3].details", containsString("12.5 ha")));
    }

    @Test void anotherReporterCannotReadTheHistory() throws Exception {
        long id = report();
        mvc.perform(as(get("/fire-incidents/" + id + "/history"), 99, "Someone", "REPORTER"))
                .andExpect(status().isForbidden());
        mvc.perform(as(get("/fire-incidents/" + id + "/history"), 20, "Officer Amine", "OFFICER"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[*].type", contains("REPORTED", "FIRE_RISK_AT_REPORT")));
    }

    @Test void deletingAnIncidentDeletesItsHistory() throws Exception {
        long id = report();
        mvc.perform(as(delete("/fire-incidents/" + id), 20, "Officer Amine", "OFFICER")).andExpect(status().isNoContent());
        mvc.perform(as(get("/fire-incidents/" + id + "/history"), 20, "Officer Amine", "OFFICER")).andExpect(status().isNotFound());
    }
}
