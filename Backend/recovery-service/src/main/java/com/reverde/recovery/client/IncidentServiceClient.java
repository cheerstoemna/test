package com.reverde.recovery.client;

import com.reverde.recovery.dto.DamageAssessmentResponse;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

/** REST client to the Incident service, resolved and load-balanced by Eureka. */
@Component
public class IncidentServiceClient {
    private final RestClient client;

    public IncidentServiceClient(RestClient.Builder builder,
                                 @Value("${reverde.incident.base-url:http://incident-service}") String baseUrl) {
        this.client = builder.baseUrl(baseUrl).build();
    }

    public IncidentResponse getIncident(long incidentId) {
        try {
            IncidentResponse response = client.get()
                .uri("/api/incidents/{id}", incidentId)
                .retrieve()
                .body(IncidentResponse.class);
            if (response == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "incident-service returned an empty incident response.");
            }
            return response;
        } catch (HttpClientErrorException.NotFound exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "Fire incident " + incidentId + " was not found.", exception);
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "incident-service is unavailable; recovery project was not created.", exception);
        }
    }

    public List<DamageAssessmentResponse> getDamageAssessments(long incidentId) {
        try {
            List<DamageAssessmentResponse> result = client.get()
                .uri("/api/incidents/{id}/damage-assessments", incidentId)
                .retrieve()
                .body(new org.springframework.core.ParameterizedTypeReference<>() { });
            return result == null ? List.of() : result;
        } catch (HttpClientErrorException.NotFound exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "Fire incident " + incidentId + " was not found.", exception);
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "incident-service is unavailable; damage assessments could not be loaded.", exception);
        }
    }

    public record IncidentResponse(Long id, Long forestZoneId, java.time.LocalDate fireDate,
                                   Double latitude, Double longitude, String status) { }
}
