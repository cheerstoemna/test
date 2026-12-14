package com.reverde.incident;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "eureka.client.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class IncidentCrudTest {
    @org.springframework.boot.test.mock.mockito.MockBean
    com.reverde.incident.client.ForestClient forests;

    @org.junit.jupiter.api.BeforeEach
    void existingZones() {
        org.mockito.Mockito.when(forests.getZone(org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call ->
            new com.reverde.incident.client.ForestZoneResponse(call.getArgument(0), "Test forest", "Test", 0.0, 0.0));
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private final String incident = "{\"forestZoneId\":1,\"fireDate\":\"2026-11-01\",\"latitude\":36.8,\"longitude\":8.7}";

    @Test void bothEntitiesCanBeManagedAndBusinessConflictsAreExplained() throws Exception {
        String created = mvc.perform(post("/fire-incidents").contentType(MediaType.APPLICATION_JSON).content(incident))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("REPORTED")).andReturn().getResponse().getContentAsString();
        long id = json.readTree(created).get("id").asLong();
        String assessment = "{\"incidentId\":" + id + ",\"burnedAreaHa\":2.5,\"severity\":\"HIGH\",\"notes\":\"Field review\"}";
        String saved = mvc.perform(post("/damage-assessments").contentType(MediaType.APPLICATION_JSON).content(assessment))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long assessmentId = json.readTree(saved).get("id").asLong();
        mvc.perform(get("/api/incidents/" + id + "/damage-assessments")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(assessmentId));
        mvc.perform(put("/fire-incidents/" + id).contentType(MediaType.APPLICATION_JSON).content(incident.replace("\"forestZoneId\":1", "\"forestZoneId\":2")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.forestZoneId").value(2));
        mvc.perform(put("/damage-assessments/" + assessmentId).contentType(MediaType.APPLICATION_JSON).content(assessment.replace("2.5", "3.5")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.burnedAreaHa").value(3.5));
        mvc.perform(delete("/fire-incidents/" + id)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Cannot delete an incident with damage assessments"));
        mvc.perform(patch("/fire-incidents/" + id + "/status").contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"CLOSED\"}"))
                .andExpect(status().isConflict());
        for (String next : new String[]{"VERIFIED", "CLOSED"}) {
            mvc.perform(patch("/fire-incidents/" + id + "/status").contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + next + "\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(next));
        }
        mvc.perform(delete("/damage-assessments/" + assessmentId)).andExpect(status().isNoContent());
        mvc.perform(delete("/fire-incidents/" + id)).andExpect(status().isNoContent());
        mvc.perform(get("/fire-incidents/" + id)).andExpect(status().isNotFound());
    }

    @Test void invalidFormsReturnFieldMessages() throws Exception {
        mvc.perform(post("/fire-incidents").contentType(MediaType.APPLICATION_JSON).content(incident.replace("\"forestZoneId\":1", "\"forestZoneId\":0")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.forestZoneId").isNotEmpty());
    }

    @Test void locationsOutsideTunisiaAreRejected() throws Exception {
        String northPole = incident.replace("\"latitude\":36.8", "\"latitude\":90").replace("\"longitude\":8.7", "\"longitude\":180");
        mvc.perform(post("/fire-incidents").contentType(MediaType.APPLICATION_JSON).content(northPole))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.latitude").value("The location must be in Tunisia (latitude 30.2 to 37.6)"))
                .andExpect(jsonPath("$.errors.longitude").value("The location must be in Tunisia (longitude 7.5 to 11.6)"));
        String paris = incident.replace("\"latitude\":36.8", "\"latitude\":48.86").replace("\"longitude\":8.7", "\"longitude\":2.35");
        mvc.perform(post("/fire-incidents").contentType(MediaType.APPLICATION_JSON).content(paris)).andExpect(status().isBadRequest());
        String djerba = incident.replace("\"latitude\":36.8", "\"latitude\":33.8").replace("\"longitude\":8.7", "\"longitude\":10.9");
        mvc.perform(post("/fire-incidents").contentType(MediaType.APPLICATION_JSON).content(djerba)).andExpect(status().isCreated());
    }
}
