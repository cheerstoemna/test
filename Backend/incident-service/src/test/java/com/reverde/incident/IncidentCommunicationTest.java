package com.reverde.incident;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.reverde.incident.entity.FireIncident;
import com.reverde.incident.entity.IncidentStatus;
import com.reverde.incident.repository.FireIncidentRepository;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "eureka.client.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class IncidentCommunicationTest {
    static final AtomicInteger upstreamStatus = new AtomicInteger(200);
    static final AtomicInteger calls = new AtomicInteger();
    static final AtomicReference<String> upstreamBody = new AtomicReference<>();
    static final AtomicReference<String> path = new AtomicReference<>();
    static final HttpServer provider = startProvider();
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired FireIncidentRepository incidents;

    static HttpServer startProvider() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                calls.incrementAndGet(); path.set(exchange.getRequestURI().toString());
                byte[] body = upstreamBody.get().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(upstreamStatus.get(), body.length);
                try (var output = exchange.getResponseBody()) { output.write(body); }
            });
            server.start(); return server;
        } catch (java.io.IOException ex) { throw new IllegalStateException(ex); }
    }

    @DynamicPropertySource static void discovery(DynamicPropertyRegistry properties) {
        properties.add("spring.cloud.discovery.client.simple.instances.forest-biodiversity-service[0].uri",
            () -> "http://127.0.0.1:" + provider.getAddress().getPort());
    }

    @BeforeEach void resetProvider() {
        upstreamStatus.set(200); calls.set(0); path.set(null);
        upstreamBody.set("{\"id\":7,\"name\":\"Test zone\",\"governorate\":\"Test\"}");
    }
    @AfterAll static void stopProvider() { provider.stop(0); }

    String request(long zone) {
        return "{\"forestZoneId\":" + zone + ",\"fireDate\":\"2026-01-01\",\"latitude\":36,\"longitude\":9}";
    }

    @Test void swaggerExposesTheIntegrationContracts() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
            .andExpect(jsonPath("$.paths['/api/incidents/{incidentId}'].get").exists())
            .andExpect(jsonPath("$.paths['/api/incidents'].get").exists())
            .andExpect(jsonPath("$.paths['/api/incidents/{incidentId}/damage-assessments'].get").exists())
            .andExpect(jsonPath("$.paths['/api/incidents/{incidentId}/context'].get").exists())
            .andExpect(jsonPath("$.paths['/api/forest-zones'].get").exists());
    }

    @Test void dropdownUsesLiveNamedZonesAndRejectsBadProviderLists() throws Exception {
        upstreamBody.set("[{\"id\":8,\"name\":\"Zaghouan\"},{\"id\":7,\"name\":\"Ain Draham\"}]");
        mvc.perform(get("/api/forest-zones")).andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(7)).andExpect(jsonPath("$[0].name").value("Ain Draham"));
        assertThat(path.get()).isEqualTo("/api/forest-zones");
        upstreamBody.set("[]");
        mvc.perform(get("/api/forest-zones")).andExpect(status().isOk()).andExpect(content().json("[]"));
        for (String body : new String[]{"null", "[null]", "[{\"id\":7}]", "[{\"id\":7,\"name\":\"A\"},{\"id\":7,\"name\":\"B\"}]", "not json"}) {
            upstreamBody.set(body);
            mvc.perform(get("/api/forest-zones")).andExpect(status().isBadGateway());
        }
        upstreamStatus.set(503);
        mvc.perform(get("/api/forest-zones")).andExpect(status().isServiceUnavailable());
    }

    @Test void contextSuppliesForestNameAndFireLocationWithoutChangingTheLocalSummary() throws Exception {
        FireIncident incident = incidents.saveAndFlush(new FireIncident(7L, LocalDate.of(2026, 1, 1), 36.0, 9.0));
        upstreamBody.set("{\"id\":7,\"name\":\"Ain Draham\",\"latitude\":37,\"longitude\":8}");
        String url = "/api/incidents/" + incident.getId();
        mvc.perform(get(url + "/context")).andExpect(status().isOk())
            .andExpect(jsonPath("$.forestZoneName").value("Ain Draham"))
            .andExpect(jsonPath("$.latitude").value(36)).andExpect(jsonPath("$.longitude").value(9))
            .andExpect(jsonPath("$.fireDate").value("2026-01-01"));
        assertThat(path.get()).isEqualTo("/api/forest-zones/7");
        upstreamBody.set("{\"id\":7,\"name\":\"Renamed forest\"}");
        mvc.perform(get(url + "/context")).andExpect(status().isOk())
            .andExpect(jsonPath("$.forestZoneName").value("Renamed forest"));
        upstreamBody.set("{\"id\":7}");
        mvc.perform(get(url + "/context")).andExpect(status().isBadGateway());
        for (int remote : new int[]{404, 503}) {
            upstreamStatus.set(remote);
            mvc.perform(get(url + "/context")).andExpect(status().is(remote));
        }
        int before = calls.get();
        mvc.perform(get(url)).andExpect(status().isOk());
        mvc.perform(get("/api/incidents/99999999/context")).andExpect(status().isNotFound());
        assertThat(calls.get()).isEqualTo(before);
    }

    @Test void actualFeignClientValidatesZoneAndReadContractsStayLocal() throws Exception {
        String body = mvc.perform(post("/fire-incidents").contentType(MediaType.APPLICATION_JSON).content(request(7)))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = json.readTree(body).get("id").asLong();
        assertThat(path.get()).isEqualTo("/api/forest-zones/7");
        assertThat(calls.get()).isEqualTo(1);
        upstreamStatus.set(503);
        mvc.perform(get("/api/incidents/" + id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(id)).andExpect(jsonPath("$.status").value("REPORTED"))
            .andExpect(jsonPath("$.forestZoneId").value(7)).andExpect(jsonPath("$.latitude").value(36))
            .andExpect(jsonPath("$.longitude").value(9)).andExpect(jsonPath("$.fireDate").value("2026-01-01"));
        mvc.perform(get("/api/incidents/" + id + "/damage-assessments")).andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(put("/fire-incidents/" + id).contentType(MediaType.APPLICATION_JSON).content(request(7)))
            .andExpect(status().isOk());
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test void missingUnavailableAndMalformedZonesNeverSaveAnIncident() throws Exception {
        long before = incidents.count();
        for (int remote : new int[]{404, 503}) {
            upstreamStatus.set(remote);
            mvc.perform(post("/fire-incidents").contentType(MediaType.APPLICATION_JSON).content(request(7)))
                .andExpect(status().is(remote)).andExpect(jsonPath("$.detail").isNotEmpty());
            assertThat(incidents.count()).isEqualTo(before);
        }
        upstreamStatus.set(200);
        for (String malformed : new String[]{"{\"id\":999}", "not json", "null"}) {
            upstreamBody.set(malformed);
            mvc.perform(post("/fire-incidents").contentType(MediaType.APPLICATION_JSON).content(request(7)))
                .andExpect(status().isBadGateway());
            assertThat(incidents.count()).isEqualTo(before);
        }
    }

    @Test void failedZoneChangeKeepsOriginalIncident() throws Exception {
        FireIncident incident = incidents.saveAndFlush(new FireIncident(7L, LocalDate.of(2026, 1, 1), 36.0, 9.0));
        upstreamStatus.set(404);
        mvc.perform(put("/fire-incidents/" + incident.getId()).contentType(MediaType.APPLICATION_JSON).content(request(8)))
            .andExpect(status().isNotFound());
        assertThat(incident.getForestZoneId()).isEqualTo(7L);
    }

    @Test void zoneIsLockedOnceIncidentIsVerifiedOrClosed() throws Exception {
        for (IncidentStatus locked : new IncidentStatus[]{IncidentStatus.VERIFIED, IncidentStatus.CLOSED}) {
            FireIncident incident = new FireIncident(7L, LocalDate.of(2026, 1, 1), 36.0, 9.0);
            incident.setStatus(locked);
            incidents.saveAndFlush(incident);
            mvc.perform(put("/fire-incidents/" + incident.getId()).contentType(MediaType.APPLICATION_JSON).content(request(8)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.detail").isNotEmpty());
            assertThat(incidents.findById(incident.getId()).orElseThrow().getForestZoneId()).isEqualTo(7L);
            // Other fields can still be corrected while the zone stays the same.
            mvc.perform(put("/fire-incidents/" + incident.getId()).contentType(MediaType.APPLICATION_JSON).content(request(7)))
                .andExpect(status().isOk());
        }
        assertThat(calls.get()).isZero();
    }

    @Test void reportedIncidentCanStillChangeZone() throws Exception {
        FireIncident incident = incidents.saveAndFlush(new FireIncident(7L, LocalDate.of(2026, 1, 1), 36.0, 9.0));
        upstreamBody.set("{\"id\":8,\"name\":\"Other zone\"}");
        mvc.perform(put("/fire-incidents/" + incident.getId()).contentType(MediaType.APPLICATION_JSON).content(request(8)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.forestZoneId").value(8));
    }

    @Test void summaryFiltersSelectOnlyRequestedZoneAndStatus() throws Exception {
        FireIncident verified = new FireIncident(7L, LocalDate.of(2026, 1, 1), 36.0, 9.0);
        verified.setStatus(IncidentStatus.VERIFIED);
        incidents.saveAndFlush(verified);
        incidents.saveAndFlush(new FireIncident(7L, LocalDate.of(2026, 1, 1), 36.0, 9.0));
        incidents.saveAndFlush(new FireIncident(8L, LocalDate.of(2026, 1, 1), 36.0, 9.0));
        mvc.perform(get("/api/incidents?forestZoneId=7&status=VERIFIED")).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(verified.getId()));
        mvc.perform(get("/api/incidents?forestZoneId=0")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/incidents/99999999")).andExpect(status().isNotFound());
        assertThat(calls.get()).isZero();
    }
}
