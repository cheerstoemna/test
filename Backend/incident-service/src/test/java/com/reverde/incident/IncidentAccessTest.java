package com.reverde.incident;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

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

/** The user comes from the gateway as X-User-Id / X-User-Name / X-User-Role. */
@SpringBootTest(properties = "eureka.client.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class IncidentAccessTest {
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

    private long report(long userId, String name) throws Exception {
        String body = mvc.perform(as(post("/fire-incidents"), userId, name, "REPORTER")
                        .contentType(MediaType.APPLICATION_JSON).content(INCIDENT))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reportedBy").value(userId))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("id").asLong();
    }

    @Test void theReporterIsRecordedWithAnEncodedName() throws Exception {
        mvc.perform(as(post("/fire-incidents"), 5, "Am%C3%AFra+Ben+Salah", "REPORTER")
                        .contentType(MediaType.APPLICATION_JSON).content(INCIDENT))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reportedBy").value(5))
                .andExpect(jsonPath("$.reporterName").value("Amïra Ben Salah"));
    }

    @Test void reportersOnlySeeTheirOwnReports() throws Exception {
        long mine = report(10, "Sami");
        long theirs = report(11, "Lina");

        mvc.perform(as(get("/fire-incidents"), 10, "Sami", "REPORTER")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(mine));
        mvc.perform(as(get("/fire-incidents/" + mine), 10, "Sami", "REPORTER")).andExpect(status().isOk());
        mvc.perform(as(get("/fire-incidents/" + theirs), 10, "Sami", "REPORTER")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("You can only open the incidents you reported."));
        mvc.perform(as(get("/fire-incidents/" + theirs + "/photos"), 10, "Sami", "REPORTER")).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/incidents/" + mine), 10, "Sami", "REPORTER")).andExpect(status().isForbidden());

        // Officers see everything.
        mvc.perform(as(get("/fire-incidents"), 1, "Officer", "OFFICER")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        mvc.perform(as(get("/fire-incidents/" + theirs), 1, "Officer", "OFFICER")).andExpect(status().isOk());
    }

    @Test void onlyOfficersVerifyCloseDeleteAndAssess() throws Exception {
        long id = report(20, "Sami");
        String verify = "{\"status\":\"VERIFIED\"}";
        mvc.perform(as(patch("/fire-incidents/" + id + "/status"), 20, "Sami", "REPORTER")
                        .contentType(MediaType.APPLICATION_JSON).content(verify))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.detail").value("Only an officer can verify or close an incident."));
        mvc.perform(as(delete("/fire-incidents/" + id), 20, "Sami", "REPORTER")).andExpect(status().isForbidden());
        String assessment = "{\"incidentId\":" + id + ",\"burnedAreaHa\":1,\"severity\":\"LOW\"}";
        mvc.perform(as(post("/damage-assessments"), 20, "Sami", "REPORTER")
                .contentType(MediaType.APPLICATION_JSON).content(assessment)).andExpect(status().isForbidden());

        mvc.perform(as(patch("/fire-incidents/" + id + "/status"), 1, "Officer", "OFFICER")
                        .contentType(MediaType.APPLICATION_JSON).content(verify))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("VERIFIED"));
        mvc.perform(as(post("/damage-assessments"), 2, "Admin", "ADMIN")
                .contentType(MediaType.APPLICATION_JSON).content(assessment)).andExpect(status().isCreated());
        // The reporter sees the assessment of their own report only.
        mvc.perform(as(get("/damage-assessments"), 20, "Sami", "REPORTER")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(as(get("/damage-assessments"), 21, "Other", "REPORTER")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test void reportersEditTheirReportOnlyUntilAnOfficerVerifiesIt() throws Exception {
        long id = report(30, "Sami");
        String moved = INCIDENT.replace("\"latitude\":36.8", "\"latitude\":36.9");
        mvc.perform(as(put("/fire-incidents/" + id), 31, "Lina", "REPORTER")
                .contentType(MediaType.APPLICATION_JSON).content(moved)).andExpect(status().isForbidden());
        mvc.perform(as(put("/fire-incidents/" + id), 30, "Sami", "REPORTER")
                .contentType(MediaType.APPLICATION_JSON).content(moved)).andExpect(status().isOk())
                .andExpect(jsonPath("$.latitude").value(36.9));
        mvc.perform(as(patch("/fire-incidents/" + id + "/status"), 1, "Officer", "OFFICER")
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"VERIFIED\"}")).andExpect(status().isOk());
        mvc.perform(as(put("/fire-incidents/" + id), 30, "Sami", "REPORTER")
                        .contentType(MediaType.APPLICATION_JSON).content(INCIDENT))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("This report was already verified by an officer and can no longer be edited."));
    }

    @Test void unknownOrMalformedRolesGetTheFewestRights() throws Exception {
        long id = report(40, "Sami");
        mvc.perform(as(get("/fire-incidents/" + id), 41, "X", "SUPERUSER")).andExpect(status().isForbidden());
        mvc.perform(as(get("/fire-incidents/" + id), 41, "X", "SERVICE")).andExpect(status().isForbidden());
        mvc.perform(get("/fire-incidents/" + id).header("X-User-Id", "abc").header("X-User-Role", "ADMIN"))
                .andExpect(status().isForbidden());
    }

    @Test void otherServicesWithoutUserHeadersWorkAsBefore() throws Exception {
        long id = report(50, "Sami");
        mvc.perform(get("/api/incidents/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        mvc.perform(get("/fire-incidents")).andExpect(status().isOk());
    }
}
