package com.reverde.incident.client;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Calls analytics-service (Python). Incident keeps the photo; Analytics only looks at it and answers. */
@Component
public class AnalyticsClient {
    private final RestClient client;

    public AnalyticsClient(@Qualifier("analyticsRestClientBuilder") RestClient.Builder builder,
                           @Value("${reverde.analytics.base-url:http://analytics-service}") String baseUrl) {
        this.client = builder.baseUrl(baseUrl).build();
    }

    /** POST /predict/fire-image: label, confidence and fingerprint of a photo. */
    public Prediction predict(byte[] image, String fileName, String contentType) {
        return call(() -> client.post().uri("/predict/fire-image").contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipart(image, fileName, contentType)).retrieve().body(Prediction.class));
    }

    /** POST /photos/fingerprint: fingerprint and camera data, works even before the model is trained. */
    public Fingerprint fingerprint(byte[] image, String fileName, String contentType) {
        return call(() -> client.post().uri("/photos/fingerprint")
                .contentType(MediaType.MULTIPART_FORM_DATA).body(multipart(image, fileName, contentType))
                .retrieve().body(Fingerprint.class));
    }

    /** POST /incidents/group: which reports probably describe the same fire. */
    public GroupingResult group(GroupingRequest request) {
        return call(() -> client.post().uri("/incidents/group").contentType(MediaType.APPLICATION_JSON)
                .body(request).retrieve().body(GroupingResult.class));
    }

    private static org.springframework.util.MultiValueMap<String, org.springframework.http.HttpEntity<?>> multipart(
            byte[] image, String fileName, String contentType) {
        MultipartBodyBuilder body = new MultipartBodyBuilder();
        // FastAPI only treats the part as a file when it has a file name.
        body.part("image", new ByteArrayResource(image) {
            @Override
            public String getFilename() {
                return fileName;
            }
        }).filename(fileName).contentType(MediaType.parseMediaType(contentType));
        return body.build();
    }

    private static <T> T call(java.util.function.Supplier<T> request) {
        T result;
        try {
            result = request.get();
        } catch (HttpClientErrorException exception) {
            // 400/413/422: Analytics refused this input; sending it again will not help.
            throw new Rejected(exception.getStatusCode().value() + " " + exception.getResponseBodyAsString());
        } catch (RestClientException | IllegalStateException exception) {
            // 5xx, model not loaded (503), timeout, refused connection or no instance in Eureka: try again later.
            throw new Unavailable(exception.getMessage());
        }
        if (result == null) {
            throw new Unavailable("analytics-service returned an empty response");
        }
        return result;
    }

    public record Prediction(String label, Double confidence, Map<String, Double> probabilities,
                             String modelVersion, Instant analyzedAt, String fingerprint, Camera camera) {}

    public record Fingerprint(String fingerprint, String algorithm, Camera camera) {}

    /** EXIF data read from the file by Analytics: when, with what and where the camera says it took the photo. */
    public record Camera(String takenAt, String cameraMake, String cameraModel, Double latitude, Double longitude,
                         Boolean hasCameraData) {}

    /** occurredAt is sent as an ISO date string ("2026-11-30"), which Analytics compares day by day. */
    public record Report(Long id, Double latitude, Double longitude, String occurredAt) {}

    public record GroupingRequest(List<Report> reports, double maxDistanceKm, double maxHoursApart) {}

    public record Group(int groupId, List<Long> incidentIds, int size, boolean likelySameFire, double maxSpreadKm) {}

    public record GroupingResult(List<Group> groups) {}

    /** Analytics could not answer now (down, slow, model not trained): the photo stays PENDING. */
    public static class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }
    }

    /** Analytics answered that this image cannot be analysed: the photo becomes FAILED. */
    public static class Rejected extends RuntimeException {
        public Rejected(String message) {
            super(message);
        }
    }
}
