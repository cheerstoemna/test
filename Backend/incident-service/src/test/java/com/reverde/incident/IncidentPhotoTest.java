package com.reverde.incident;

import com.reverde.incident.entity.FireIncident;
import com.reverde.incident.entity.IncidentPhoto;
import com.reverde.incident.entity.IncidentStatus;
import com.reverde.incident.repository.FireIncidentRepository;
import com.reverde.incident.repository.IncidentPhotoRepository;
import com.sun.net.httpserver.HttpServer;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Photo upload and the calls to analytics-service, against a fake Analytics HTTP server. */
@SpringBootTest(properties = "eureka.client.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class IncidentPhotoTest {
    record Answer(int status, String body) {}

    static final Map<String, Answer> answers = new ConcurrentHashMap<>();
    static final List<String> calls = new CopyOnWriteArrayList<>();
    static final Map<String, String> lastBody = new ConcurrentHashMap<>();
    static final HttpServer analytics = start();
    static final Path photoDir;

    static {
        try {
            photoDir = Files.createTempDirectory("incident-photos-test");
        } catch (java.io.IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired FireIncidentRepository incidents;
    @Autowired IncidentPhotoRepository photos;

    static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                calls.add(path);
                lastBody.put(path, new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
                Answer answer = answers.getOrDefault(path, new Answer(500, "{\"detail\":\"not configured\"}"));
                byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(answer.status(), body.length);
                try (var output = exchange.getResponseBody()) { output.write(body); }
            });
            server.start();
            return server;
        } catch (java.io.IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.discovery.client.simple.instances.analytics-service[0].uri",
                () -> "http://127.0.0.1:" + analytics.getAddress().getPort());
        registry.add("reverde.incident.photos.dir", photoDir::toString);
    }

    @BeforeEach void reset() {
        answers.clear();
        calls.clear();
        lastBody.clear();
    }

    @AfterAll static void stop() { analytics.stop(0); }

    static String prediction(String label, double confidence, String fingerprint) {
        return prediction(label, confidence, fingerprint, NO_CAMERA);
    }

    static String prediction(String label, double confidence, String fingerprint, String camera) {
        return "{\"label\":\"" + label + "\",\"confidence\":" + confidence + ",\"probabilities\":{},"
                + "\"modelVersion\":\"fire-cnn-v1\",\"analyzedAt\":\"2026-12-13T14:02:11Z\",\"fingerprint\":\""
                + fingerprint + "\",\"camera\":" + camera + "}";
    }

    static final String NO_CAMERA = "{\"takenAt\":null,\"cameraMake\":null,\"cameraModel\":null,"
            + "\"latitude\":null,\"longitude\":null,\"hasCameraData\":false}";

    static String camera(String takenAt, double latitude, double longitude) {
        return "{\"takenAt\":\"" + takenAt + "\",\"cameraMake\":\"samsung\",\"cameraModel\":\"SM-A546B\","
                + "\"latitude\":" + latitude + ",\"longitude\":" + longitude + ",\"hasCameraData\":true}";
    }

    static byte[] jpeg(Color colour) throws Exception {
        BufferedImage image = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        graphics.setColor(colour);
        graphics.fillRect(0, 0, 40, 30);
        graphics.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", out);
        return out.toByteArray();
    }

    FireIncident incident(IncidentStatus status) {
        FireIncident incident = new FireIncident(7L, LocalDate.of(2026, 12, 1), 36.78, 8.69);
        incident.setStatus(status);
        return incidents.saveAndFlush(incident);
    }

    org.springframework.test.web.servlet.ResultActions upload(long incidentId, byte[] bytes) throws Exception {
        return mvc.perform(multipart("/fire-incidents/" + incidentId + "/photos")
                .file(new MockMultipartFile("image", "fire.jpg", "image/jpeg", bytes)));
    }

    @Test void photoIsSavedThenAnalysedAndTheResultIsKept() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId();
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.93, "c3a1e0f07c3c1e0f")));
        upload(id, jpeg(Color.ORANGE)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.incidentId").value(id))
                .andExpect(jsonPath("$.contentType").value("image/jpeg"))
                .andExpect(jsonPath("$.analysis.status").value("DONE"))
                .andExpect(jsonPath("$.analysis.label").value("FIRE"))
                .andExpect(jsonPath("$.analysis.confidence").value(0.93))
                .andExpect(jsonPath("$.analysis.modelVersion").value("fire-cnn-v1"))
                .andExpect(jsonPath("$.analysis.review").value("FIRE_LIKELY"))
                .andExpect(jsonPath("$.possibleDuplicates").isEmpty());
        assertThat(calls).containsExactly("/predict/fire-image");
        // FastAPI needs a multipart part named "image" with a file name.
        assertThat(lastBody.get("/predict/fire-image")).contains("name=\"image\"").contains("filename=\"photo-");
        IncidentPhoto saved = photos.findByIncidentIdOrderByIdAsc(id).get(0);
        assertThat(saved.getFingerprint()).isEqualTo("c3a1e0f07c3c1e0f");
        assertThat(photoDir.resolve(saved.getStorageName())).exists();
        assertThat(incidents.findById(id).orElseThrow().getStatus()).isEqualTo(IncidentStatus.REPORTED);
    }

    java.util.List<String> warningCodes(String json) throws Exception {
        var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json).get("warnings");
        java.util.List<String> codes = new java.util.ArrayList<>();
        node.forEach(w -> codes.add(w.get("code").asText()));
        return codes;
    }

    @Test void deletingAnIncidentDeletesItsPhotosAndFiles() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId();
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.9, "0f0f0f0f0f0f0f0f")));
        upload(id, jpeg(Color.ORANGE)).andExpect(status().isCreated());
        upload(id, jpeg(Color.RED)).andExpect(status().isCreated());
        List<String> files = photos.findByIncidentIdOrderByIdAsc(id).stream().map(p -> p.getStorageName()).toList();
        assertThat(files).hasSize(2).allMatch(name -> Files.exists(photoDir.resolve(name)));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/fire-incidents/" + id))
                .andExpect(status().isNoContent());

        assertThat(incidents.existsById(id)).isFalse();
        assertThat(photos.countByIncidentId(id)).isZero();
        // Files are removed only once the delete is committed (tests roll back unless told otherwise).
        assertThat(files).allMatch(name -> Files.exists(photoDir.resolve(name)));
        org.springframework.test.context.transaction.TestTransaction.flagForCommit();
        org.springframework.test.context.transaction.TestTransaction.end();
        assertThat(files).noneMatch(name -> Files.exists(photoDir.resolve(name)));
    }

    @Test void genuinePhoneCameraPhotoRaisesNoWarning() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId(); // fire on 2026-12-01 at 36.78, 8.69
        answers.put("/predict/fire-image", new Answer(200,
                prediction("FIRE", 0.95, "abcdabcdabcdabcd", camera("2026-12-01T14:20:05+01:00", 36.781, 8.692))));
        String body = mvc.perform(multipart("/fire-incidents/" + id + "/photos")
                        .file(new MockMultipartFile("image", "p.jpg", "image/jpeg", jpeg(Color.ORANGE)))
                        .param("capturedAt", Instant.now().minusSeconds(300).toString())
                        .param("captureLatitude", "36.782").param("captureLongitude", "8.691"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.camera.model").value("SM-A546B"))
                .andExpect(jsonPath("$.camera.hasCameraData").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(warningCodes(body)).isEmpty();
    }

    @Test void imageFromTheInternetIsFlagged() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId();
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.99, "1357135713571357")));
        String body = upload(id, jpeg(Color.ORANGE)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.camera.hasCameraData").value(false))
                .andReturn().getResponse().getContentAsString();
        assertThat(warningCodes(body)).containsExactly("NO_CAPTURE_TIME", "NO_CAPTURE_LOCATION", "NO_CAMERA_DATA");
    }

    @Test void liveWebcamPhotoIsNotBlamedForMissingCameraData() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId(); // fire at 36.78, 8.69
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.93, "1111222233334444")));
        String body = mvc.perform(multipart("/fire-incidents/" + id + "/photos")
                        .file(new MockMultipartFile("image", "webcam.jpg", "image/jpeg", jpeg(Color.ORANGE)))
                        .param("capturedAt", Instant.now().toString()).param("source", "LIVE_CAMERA")
                        .param("captureLatitude", "36.781").param("captureLongitude", "8.692"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.source").value("LIVE_CAMERA"))
                .andReturn().getResponse().getContentAsString();
        assertThat(warningCodes(body)).isEmpty();
    }

    @Test void uploadsDefaultToFileAndRejectUnknownSources() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId();
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.93, "5555666677778888")));
        upload(id, jpeg(Color.RED)).andExpect(status().isCreated()).andExpect(jsonPath("$.source").value("FILE"));
        mvc.perform(multipart("/fire-incidents/" + id + "/photos")
                        .file(new MockMultipartFile("image", "x.jpg", "image/jpeg", jpeg(Color.BLUE)))
                        .param("source", "SCREENSHOT"))
                .andExpect(status().isBadRequest());
    }

    @Test void oldPhotoFromElsewhereIsFlagged() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId();
        answers.put("/predict/fire-image", new Answer(200,
                prediction("FIRE", 0.97, "2468246824682468", camera("2021-06-01T10:00:00", 36.40, 10.11))));
        String body = mvc.perform(multipart("/fire-incidents/" + id + "/photos")
                        .file(new MockMultipartFile("image", "old.jpg", "image/jpeg", jpeg(Color.RED)))
                        .param("capturedAt", Instant.now().minus(java.time.Duration.ofDays(3)).toString())
                        .param("captureLatitude", "36.40").param("captureLongitude", "10.11"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.warnings[?(@.code=='TAKEN_LONG_BEFORE_UPLOAD')].message")
                        .value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("3 days"))))
                .andReturn().getResponse().getContentAsString();
        assertThat(warningCodes(body)).containsExactly("TAKEN_LONG_BEFORE_UPLOAD", "TAKEN_FAR_FROM_INCIDENT",
                "CAMERA_DATE_DIFFERS", "CAMERA_GPS_FAR");
    }

    @Test void uncertainOrNoFireResultsAskTheOfficerToReview() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId();
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.55, "0000000000000001")));
        upload(id, jpeg(Color.ORANGE)).andExpect(jsonPath("$.analysis.review").value("NEEDS_REVIEW"));
        answers.put("/predict/fire-image", new Answer(200, prediction("NO_FIRE", 0.98, "ffffffffffffffff")));
        upload(id, jpeg(Color.GREEN)).andExpect(jsonPath("$.analysis.review").value("NEEDS_REVIEW"));
    }

    @Test void analyticsWithoutModelKeepsPhotoPendingButStillFingerprintsIt() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId();
        answers.put("/predict/fire-image", new Answer(503, "{\"detail\":\"The fire model is not loaded.\"}"));
        answers.put("/photos/fingerprint", new Answer(200, "{\"fingerprint\":\"00ff00ff00ff00ff\",\"algorithm\":\"phash-64\","
                + "\"camera\":" + camera("2026-12-01T09:00:00", 36.78, 8.69) + "}"));
        String body = upload(id, jpeg(Color.RED)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.analysis.status").value("PENDING"))
                .andExpect(jsonPath("$.analysis.review").value("PENDING"))
                .andExpect(jsonPath("$.analysis.error").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        assertThat(calls).containsExactly("/predict/fire-image", "/photos/fingerprint");
        long photoId = Long.parseLong(body.replaceAll(".*?\"id\":(\\d+).*", "$1"));
        assertThat(photos.findById(photoId).orElseThrow().getFingerprint()).isEqualTo("00ff00ff00ff00ff");
        assertThat(photos.findById(photoId).orElseThrow().getCameraModel()).isEqualTo("SM-A546B");

        // Once the model is trained, the same photo is analysed again on request.
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.88, "00ff00ff00ff00ff")));
        mvc.perform(post("/fire-incidents/" + id + "/photos/" + photoId + "/analysis")).andExpect(status().isOk())
                .andExpect(jsonPath("$.analysis.status").value("DONE"))
                .andExpect(jsonPath("$.analysis.error").doesNotExist());
    }

    @Test void stoppedAnalyticsNeverLosesTheReport() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId();
        // Nothing configured: every Analytics call answers 500.
        upload(id, jpeg(Color.RED)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.analysis.status").value("PENDING"));
        assertThat(photos.countByIncidentId(id)).isEqualTo(1);
    }

    @Test void imageRejectedByAnalyticsIsMarkedFailed() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId();
        answers.put("/predict/fire-image", new Answer(400, "{\"detail\":\"The file is not a readable image.\"}"));
        upload(id, jpeg(Color.RED)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.analysis.status").value("FAILED"))
                .andExpect(jsonPath("$.analysis.error").value(org.hamcrest.Matchers.containsString("not a readable image")));
    }

    @Test void filesThatAreNotPhotosAreRefusedBeforeAnything() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId();
        mvc.perform(multipart("/fire-incidents/" + id + "/photos")
                        .file(new MockMultipartFile("image", "virus.jpg", "image/jpeg", "MZ not an image".getBytes())))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").isNotEmpty());
        mvc.perform(multipart("/fire-incidents/" + id + "/photos")
                        .file(new MockMultipartFile("image", "empty.jpg", "image/jpeg", new byte[0])))
                .andExpect(status().isBadRequest());
        assertThat(photos.countByIncidentId(id)).isZero();
        assertThat(calls).isEmpty();
    }

    @Test void incidentRulesAndCaptureDetailsAreChecked() throws Exception {
        upload(99999999L, jpeg(Color.RED)).andExpect(status().isNotFound());
        long closed = incident(IncidentStatus.CLOSED).getId();
        upload(closed, jpeg(Color.RED)).andExpect(status().isConflict());

        long id = incident(IncidentStatus.VERIFIED).getId();
        mvc.perform(multipart("/fire-incidents/" + id + "/photos").file(new MockMultipartFile("image", "a.jpg",
                        "image/jpeg", jpeg(Color.RED))).param("captureLatitude", "36.7"))
                .andExpect(status().isBadRequest());
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.9, "1111111111111111")));
        mvc.perform(multipart("/fire-incidents/" + id + "/photos").file(new MockMultipartFile("image", "a.jpg",
                        "image/jpeg", jpeg(Color.RED))).param("capturedAt", "2026-12-01T10:15:00Z")
                        .param("captureLatitude", "36.7").param("captureLongitude", "8.6"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.capturedAt").value("2026-12-01T10:15:00Z"))
                .andExpect(jsonPath("$.captureLatitude").value(36.7));

        for (int i = 0; i < 9; i++) {
            photos.save(new IncidentPhoto(id, "filler-" + i + ".jpg", null, "image/jpeg", 1, "x" + i, Instant.now()));
        }
        upload(id, jpeg(Color.BLUE)).andExpect(status().isConflict());
    }

    @Test void sameFileAndSamePictureAreFlaggedAcrossIncidents() throws Exception {
        long first = incident(IncidentStatus.REPORTED).getId();
        long second = incident(IncidentStatus.REPORTED).getId();
        byte[] photo = jpeg(Color.ORANGE);
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.9, "f0f0f0f0f0f0f0f0")));
        upload(first, photo).andExpect(status().isCreated());
        // Exact same bytes on another incident.
        upload(second, photo).andExpect(jsonPath("$.possibleDuplicates[0].match").value("SAME_FILE"))
                .andExpect(jsonPath("$.warnings[*].code").value(org.hamcrest.Matchers.hasItem("SAME_PHOTO_ELSEWHERE")))
                .andExpect(jsonPath("$.possibleDuplicates[0].incidentId").value(first));
        // Different file, nearly the same fingerprint (2 bits differ): the same picture re-saved.
        // It matches both earlier copies of that picture.
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.9, "f0f0f0f0f0f0f0f3")));
        upload(second, jpeg(Color.YELLOW))
                .andExpect(jsonPath("$.possibleDuplicates.length()").value(2))
                .andExpect(jsonPath("$.possibleDuplicates[*].match").value(
                        org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("SAME_PICTURE"))))
                .andExpect(jsonPath("$.possibleDuplicates[*].distance").value(
                        org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(2))));
        // A clearly different picture is not flagged.
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.9, "0f0f0f0f0f0f0f0f")));
        upload(second, jpeg(Color.BLUE)).andExpect(jsonPath("$.possibleDuplicates").isEmpty());
        mvc.perform(get("/fire-incidents/" + first + "/photos")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].possibleDuplicates.length()").value(2));
    }

    @Test void photoFileCanBeDownloadedOnlyThroughItsIncident() throws Exception {
        long id = incident(IncidentStatus.REPORTED).getId();
        byte[] photo = jpeg(Color.ORANGE);
        answers.put("/predict/fire-image", new Answer(200, prediction("FIRE", 0.9, "1234123412341234")));
        upload(id, photo).andExpect(status().isCreated());
        long photoId = photos.findByIncidentIdOrderByIdAsc(id).get(0).getId();
        mvc.perform(get("/fire-incidents/" + id + "/photos/" + photoId + "/file")).andExpect(status().isOk())
                .andExpect(content().contentType("image/jpeg")).andExpect(content().bytes(photo));
        mvc.perform(get("/fire-incidents/" + id + "/photos/" + photoId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.analysis.label").value("FIRE"));
        long other = incident(IncidentStatus.REPORTED).getId();
        mvc.perform(get("/fire-incidents/" + other + "/photos/" + photoId)).andExpect(status().isNotFound());
    }

    @Test void sameFireSuggestionsComeFromAnalytics() throws Exception {
        FireIncident target = incident(IncidentStatus.REPORTED);
        FireIncident nearby = incident(IncidentStatus.VERIFIED);
        FireIncident far = incidents.saveAndFlush(new FireIncident(9L, LocalDate.of(2026, 12, 2), 36.40, 10.11));
        incidents.saveAndFlush(new FireIncident(7L, LocalDate.of(2026, 12, 10), 36.78, 8.69)); // a week later
        answers.put("/incidents/group", new Answer(200, "{\"groups\":[{\"groupId\":1,\"incidentIds\":["
                + target.getId() + "," + nearby.getId() + "],\"size\":2,\"likelySameFire\":true,\"maxSpreadKm\":0.4},"
                + "{\"groupId\":2,\"incidentIds\":[" + far.getId() + "],\"size\":1,\"likelySameFire\":false,\"maxSpreadKm\":0}]}"));
        mvc.perform(get("/fire-incidents/" + target.getId() + "/same-fire")).andExpect(status().isOk())
                .andExpect(jsonPath("$.possibleSameFire.length()").value(1))
                .andExpect(jsonPath("$.possibleSameFire[0].id").value(nearby.getId()))
                .andExpect(jsonPath("$.maxSpreadKm").value(0.4))
                .andExpect(jsonPath("$.reportsCompared").value(org.hamcrest.Matchers.greaterThanOrEqualTo(3)));
        String sent = lastBody.get("/incidents/group");
        assertThat(sent).contains("\"occurredAt\":\"2026-12-01\"").doesNotContain("2026-12-10");

        answers.put("/incidents/group", new Answer(500, "{}"));
        mvc.perform(get("/fire-incidents/" + target.getId() + "/same-fire")).andExpect(status().isServiceUnavailable());
        mvc.perform(get("/fire-incidents/" + target.getId() + "/same-fire?maxDistanceKm=0")).andExpect(status().isBadRequest());
    }
}
