package com.reverde.incident.service;

import com.reverde.incident.client.AnalyticsClient;
import com.reverde.incident.dto.IncidentPhotoResponse;
import com.reverde.incident.dto.IncidentPhotoResponse.Analysis;
import com.reverde.incident.dto.IncidentPhotoResponse.DuplicateMatch;
import com.reverde.incident.dto.IncidentSummary;
import com.reverde.incident.dto.SameFireResponse;
import com.reverde.incident.entity.FireIncident;
import com.reverde.incident.entity.IncidentPhoto;
import com.reverde.incident.entity.IncidentStatus;
import com.reverde.incident.entity.PhotoAnalysisStatus;
import com.reverde.incident.entity.PhotoSource;
import com.reverde.incident.repository.FireIncidentRepository;
import com.reverde.incident.repository.IncidentPhotoRepository;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Photo evidence for incidents. The photo is always saved first; analytics-service is asked afterwards,
 * so a slow or stopped Analytics never loses a report: the analysis just stays PENDING and can be retried.
 * Nothing here changes the incident status: the officer verifies.
 */
@Service
public class IncidentPhotoService {
    static final int MAX_PHOTOS_PER_INCIDENT = 10;
    static final int SAME_PICTURE_MAX_DISTANCE = 10;
    static final double SAME_FIRE_MAX_HOURS = 6;
    /** A photo taken more than this long before it was sent is probably not of the fire happening now. */
    static final Duration MAX_CAPTURE_DELAY = Duration.ofMinutes(60);
    /** A photo taken further than this from the reported location is probably not of this fire. */
    static final double MAX_CAPTURE_DISTANCE_KM = 5;

    private final IncidentPhotoRepository photos;
    private final FireIncidentRepository incidents;
    private final FireIncidentService incidentService;
    private final PhotoStorage storage;
    private final AnalyticsClient analytics;
    private final double reviewThreshold;
    private final IncidentHistory history;

    public IncidentPhotoService(IncidentPhotoRepository photos, FireIncidentRepository incidents,
                                FireIncidentService incidentService, PhotoStorage storage, AnalyticsClient analytics,
                                IncidentHistory history,
                                @Value("${reverde.incident.photos.review-threshold:0.70}") double reviewThreshold) {
        this.photos = photos;
        this.history = history;
        this.incidents = incidents;
        this.incidentService = incidentService;
        this.storage = storage;
        this.analytics = analytics;
        this.reviewThreshold = reviewThreshold;
    }

    public IncidentPhotoResponse upload(Long incidentId, MultipartFile file, Instant capturedAt,
                                        Double captureLatitude, Double captureLongitude) {
        return upload(incidentId, file, capturedAt, captureLatitude, captureLongitude, PhotoSource.FILE);
    }

    public IncidentPhotoResponse upload(Long incidentId, MultipartFile file, Instant capturedAt,
                                        Double captureLatitude, Double captureLongitude, PhotoSource source) {
        FireIncident incident = incidentService.getIncidentById(incidentId);
        if (incident.getStatus() == IncidentStatus.CLOSED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Photos cannot be added to a CLOSED incident.");
        }
        if (photos.countByIncidentId(incidentId) >= MAX_PHOTOS_PER_INCIDENT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "An incident can have at most " + MAX_PHOTOS_PER_INCIDENT + " photos.");
        }
        validateCapture(capturedAt, captureLatitude, captureLongitude);
        byte[] bytes = read(file);
        PhotoStorage.ImageType type = PhotoStorage.detect(bytes);

        String storageName = storage.store(bytes, type);
        IncidentPhoto photo = new IncidentPhoto(incidentId, storageName, cleanName(file.getOriginalFilename()),
                type.contentType, bytes.length, PhotoStorage.sha256(bytes), Instant.now());
        photo.setCapturedAt(capturedAt);
        photo.setCaptureLatitude(captureLatitude);
        photo.setCaptureLongitude(captureLongitude);
        photo.setSource(source);
        try {
            photo = photos.saveAndFlush(photo);
        } catch (RuntimeException exception) {
            storage.deleteQuietly(storageName);
            throw exception;
        }
        analyze(photo, bytes);
        IncidentPhoto saved = photos.save(photo);
        history.record(incidentId, com.reverde.incident.entity.IncidentEventType.PHOTO_ADDED,
                "Photo #" + saved.getId() + (saved.getSource() == PhotoSource.LIVE_CAMERA ? " (live camera)" : " (file)")
                        + analysisText(saved));
        return toResponse(saved, incident, fingerprintedPhotos());
    }

    public List<IncidentPhotoResponse> list(Long incidentId) {
        FireIncident incident = incidentService.getIncidentById(incidentId);
        List<IncidentPhoto> others = fingerprintedPhotos();
        return photos.findByIncidentIdOrderByIdAsc(incidentId).stream().map(p -> toResponse(p, incident, others)).toList();
    }

    public IncidentPhotoResponse get(Long incidentId, Long photoId) {
        IncidentPhoto photo = require(incidentId, photoId);
        return toResponse(photo, incidentService.getIncidentById(incidentId), fingerprintedPhotos());
    }

    public IncidentPhoto file(Long incidentId, Long photoId) {
        return require(incidentId, photoId);
    }

    public byte[] bytes(IncidentPhoto photo) {
        return storage.read(photo.getStorageName());
    }

    /** Ask Analytics again, for example after it was down or after the model was trained. */
    public IncidentPhotoResponse reanalyze(Long incidentId, Long photoId) {
        IncidentPhoto photo = require(incidentId, photoId);
        analyze(photo, storage.read(photo.getStorageName()));
        IncidentPhoto saved = photos.save(photo);
        history.record(incidentId, com.reverde.incident.entity.IncidentEventType.PHOTO_REANALYZED,
                "Photo #" + saved.getId() + analysisText(saved));
        return toResponse(saved, incidentService.getIncidentById(incidentId), fingerprintedPhotos());
    }

    /** " · FIRE 98% (fire-resnet18-v1)", or why there is no result. */
    private static String analysisText(IncidentPhoto photo) {
        if (photo.getLabel() == null || photo.getConfidence() == null) return " · not analysed (Analytics unavailable)";
        return " · " + photo.getLabel() + " " + Math.round(photo.getConfidence() * 100) + "%"
                + (photo.getModelVersion() == null ? "" : " (" + photo.getModelVersion() + ")");
    }

    /** Incidents from the day before to the day after that are probably the same fire, according to Analytics. */
    public SameFireResponse sameFire(Long incidentId, double maxDistanceKm) {
        if (maxDistanceKm <= 0 || maxDistanceKm > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "maxDistanceKm must be between 0 and 50.");
        }
        FireIncident incident = incidentService.getIncidentById(incidentId);
        List<FireIncident> nearby = incidents.findByFireDateBetweenOrderByIdAsc(
                incident.getFireDate().minusDays(1), incident.getFireDate().plusDays(1));
        if (nearby.size() < 2) {
            return new SameFireResponse(incidentId, List.of(), 0, nearby.size(), maxDistanceKm);
        }
        List<AnalyticsClient.Report> reports = nearby.stream().map(i -> new AnalyticsClient.Report(
                i.getId(), i.getLatitude(), i.getLongitude(), i.getFireDate().toString())).toList();
        AnalyticsClient.GroupingResult result;
        try {
            result = analytics.group(new AnalyticsClient.GroupingRequest(reports, maxDistanceKm, SAME_FIRE_MAX_HOURS));
        } catch (AnalyticsClient.Unavailable exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Analytics is unavailable; same-fire suggestions cannot be computed now.", exception);
        } catch (AnalyticsClient.Rejected exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Analytics refused the grouping request.", exception);
        }
        AnalyticsClient.Group group = result.groups() == null ? null : result.groups().stream()
                .filter(g -> g.incidentIds() != null && g.incidentIds().contains(incidentId)).findFirst().orElse(null);
        if (group == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Analytics returned groups without this incident.");
        }
        List<IncidentSummary> others = nearby.stream()
                .filter(i -> !i.getId().equals(incidentId) && group.incidentIds().contains(i.getId()))
                .map(IncidentSummary::from).toList();
        return new SameFireResponse(incidentId, others, group.maxSpreadKm(), nearby.size(), maxDistanceKm);
    }

    private void analyze(IncidentPhoto photo, byte[] bytes) {
        String name = "photo-" + photo.getId() + "." + extension(photo.getContentType());
        try {
            AnalyticsClient.Prediction prediction = analytics.predict(bytes, name, photo.getContentType());
            if (prediction.label() == null || prediction.confidence() == null) {
                photo.markPending("Analytics returned an incomplete result.");
            } else {
                photo.recordAnalysis(prediction.label(), Math.max(0, Math.min(1, prediction.confidence())),
                        prediction.modelVersion(),
                        prediction.analyzedAt() == null ? Instant.now() : prediction.analyzedAt());
            }
            if (prediction.fingerprint() != null) {
                photo.setFingerprint(prediction.fingerprint());
            }
            recordCamera(photo, prediction.camera());
        } catch (AnalyticsClient.Unavailable exception) {
            photo.markPending("Analytics unavailable: " + exception.getMessage());
            // The model may be missing or busy while fingerprints still work: keep duplicate detection going.
            if (photo.getFingerprint() == null || !photo.isCameraChecked()) {
                try {
                    AnalyticsClient.Fingerprint result = analytics.fingerprint(bytes, name, photo.getContentType());
                    photo.setFingerprint(result.fingerprint());
                    recordCamera(photo, result.camera());
                } catch (RuntimeException ignored) {
                    // Retried with the analysis later.
                }
            }
        } catch (AnalyticsClient.Rejected exception) {
            photo.markFailed("Analytics rejected the image: " + exception.getMessage());
        }
    }

    private static void recordCamera(IncidentPhoto photo, AnalyticsClient.Camera camera) {
        if (camera != null) {
            photo.recordCamera(camera.takenAt(), camera.cameraMake(), camera.cameraModel(),
                    camera.latitude(), camera.longitude());
        }
    }

    private IncidentPhotoResponse toResponse(IncidentPhoto photo, FireIncident incident, List<IncidentPhoto> fingerprinted) {
        List<DuplicateMatch> matches = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (IncidentPhoto same : photos.findBySha256AndIdNot(photo.getSha256(), photo.getId())) {
            matches.add(new DuplicateMatch(same.getId(), same.getIncidentId(), "SAME_FILE", 0));
            seen.add(same.getId());
        }
        if (photo.getFingerprint() != null) {
            for (IncidentPhoto other : fingerprinted) {
                if (other.getId().equals(photo.getId()) || seen.contains(other.getId())) {
                    continue;
                }
                int distance = distance(photo.getFingerprint(), other.getFingerprint());
                if (distance >= 0 && distance <= SAME_PICTURE_MAX_DISTANCE) {
                    matches.add(new DuplicateMatch(other.getId(), other.getIncidentId(), "SAME_PICTURE", distance));
                }
            }
        }
        Analysis analysis = new Analysis(photo.getAnalysisStatus(), photo.getLabel(), photo.getConfidence(),
                photo.getModelVersion(), photo.getAnalyzedAt(), review(photo), photo.getAnalysisError());
        IncidentPhotoResponse.Camera camera = photo.isCameraChecked() ? new IncidentPhotoResponse.Camera(
                photo.getCameraTakenAt(), photo.getCameraMake(), photo.getCameraModel(), photo.getCameraLatitude(),
                photo.getCameraLongitude(), hasCameraData(photo)) : null;
        return new IncidentPhotoResponse(photo.getId(), photo.getIncidentId(), photo.getOriginalName(),
                photo.getContentType(), photo.getSizeBytes(), photo.getUploadedAt(), photo.getCapturedAt(),
                photo.getCaptureLatitude(), photo.getCaptureLongitude(), photo.getSource(), analysis, camera, matches,
                warnings(photo, incident, matches));
    }

    /**
     * Reasons to doubt that this photo shows this fire. Each one is a hint for the officer: none rejects the
     * photo, and a genuine photo can trigger one (for example when GPS was refused on the phone).
     */
    static List<IncidentPhotoResponse.Warning> warnings(IncidentPhoto photo, FireIncident incident,
                                                        List<DuplicateMatch> duplicates) {
        List<IncidentPhotoResponse.Warning> warnings = new ArrayList<>();
        if (photo.getCapturedAt() == null) {
            warnings.add(warning("NO_CAPTURE_TIME", "The app did not say when the photo was taken: "
                    + "it may not come from the in-app camera."));
        } else if (photo.getCapturedAt().isBefore(photo.getUploadedAt().minus(MAX_CAPTURE_DELAY))) {
            warnings.add(warning("TAKEN_LONG_BEFORE_UPLOAD", "Taken " + describe(Duration.between(
                    photo.getCapturedAt(), photo.getUploadedAt())) + " before it was sent."));
        }
        if (photo.getCaptureLatitude() == null) {
            warnings.add(warning("NO_CAPTURE_LOCATION", "The app did not send where the photo was taken."));
        } else {
            double km = distanceKm(photo.getCaptureLatitude(), photo.getCaptureLongitude(),
                    incident.getLatitude(), incident.getLongitude());
            if (km > MAX_CAPTURE_DISTANCE_KM) {
                warnings.add(warning("TAKEN_FAR_FROM_INCIDENT",
                        String.format(java.util.Locale.ROOT, "Taken %.1f km from the reported fire.", km)));
            }
        }
        if (photo.isCameraChecked()) {
            // A live webcam picture is built by the browser and never has camera data: not suspicious.
            if (!hasCameraData(photo) && photo.getSource() != PhotoSource.LIVE_CAMERA) {
                warnings.add(warning("NO_CAMERA_DATA", "The file has no camera information: "
                        + "typical of internet images, screenshots or edited photos."));
            }
            java.time.LocalDate cameraDay = cameraDay(photo.getCameraTakenAt());
            if (cameraDay != null && Math.abs(java.time.temporal.ChronoUnit.DAYS.between(cameraDay, incident.getFireDate())) > 1) {
                warnings.add(warning("CAMERA_DATE_DIFFERS", "The camera says it was taken on " + cameraDay
                        + ", but the fire was reported on " + incident.getFireDate() + "."));
            }
            if (photo.getCameraLatitude() != null) {
                double km = distanceKm(photo.getCameraLatitude(), photo.getCameraLongitude(),
                        incident.getLatitude(), incident.getLongitude());
                if (km > MAX_CAPTURE_DISTANCE_KM) {
                    warnings.add(warning("CAMERA_GPS_FAR", String.format(java.util.Locale.ROOT,
                            "The camera's GPS places it %.1f km from the reported fire.", km)));
                }
            }
        }
        if (!duplicates.isEmpty()) {
            warnings.add(warning("SAME_PHOTO_ELSEWHERE", "The same photo was already sent "
                    + (duplicates.size() == 1 ? "once" : duplicates.size() + " times") + " (see possibleDuplicates)."));
        }
        return warnings;
    }

    private static IncidentPhotoResponse.Warning warning(String code, String message) {
        return new IncidentPhotoResponse.Warning(code, message);
    }

    private static boolean hasCameraData(IncidentPhoto photo) {
        return photo.getCameraTakenAt() != null || photo.getCameraMake() != null || photo.getCameraModel() != null;
    }

    /** The day part of the camera time ("2026-12-13T14:20:05+01:00" -> 2026-12-13); null if unreadable. */
    static java.time.LocalDate cameraDay(String takenAt) {
        if (takenAt == null || takenAt.length() < 10) {
            return null;
        }
        try {
            return java.time.LocalDate.parse(takenAt.substring(0, 10));
        } catch (java.time.format.DateTimeParseException exception) {
            return null;
        }
    }

    private static String describe(Duration delay) {
        long hours = delay.toHours();
        if (hours >= 48) {
            return delay.toDays() + " days";
        }
        return hours >= 1 ? hours + " h " + delay.toMinutesPart() + " min" : delay.toMinutes() + " min";
    }

    /** Great-circle (haversine) distance in kilometres. */
    static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double h = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.pow(Math.sin(dLon / 2), 2);
        return 2 * 6371.0088 * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    private String review(IncidentPhoto photo) {
        if (photo.getAnalysisStatus() != PhotoAnalysisStatus.DONE) {
            return photo.getAnalysisStatus().name();
        }
        boolean fire = "FIRE".equals(photo.getLabel()) || "SMOKE".equals(photo.getLabel());
        return fire && photo.getConfidence() >= reviewThreshold ? "FIRE_LIKELY" : "NEEDS_REVIEW";
    }

    /** Differing bits between two 64-bit fingerprints written as 16 hex characters; -1 if unreadable. */
    static int distance(String first, String second) {
        try {
            return Long.bitCount(Long.parseUnsignedLong(first, 16) ^ Long.parseUnsignedLong(second, 16));
        } catch (NumberFormatException exception) {
            return -1;
        }
    }

    private List<IncidentPhoto> fingerprintedPhotos() {
        return photos.findByFingerprintIsNotNull();
    }

    private IncidentPhoto require(Long incidentId, Long photoId) {
        incidentService.getIncidentById(incidentId);
        return photos.findByIdAndIncidentId(photoId, incidentId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Photo " + photoId + " not found for incident " + incidentId));
    }

    private static byte[] read(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Send a photo in the 'image' field.");
        }
        try {
            return file.getBytes();
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The photo could not be read.", exception);
        }
    }

    private static void validateCapture(Instant capturedAt, Double latitude, Double longitude) {
        if (capturedAt != null && capturedAt.isAfter(Instant.now().plus(Duration.ofMinutes(5)))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "capturedAt cannot be in the future.");
        }
        if ((latitude == null) != (longitude == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Send both captureLatitude and captureLongitude, or neither.");
        }
        if (latitude != null && (latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Capture coordinates are out of range.");
        }
    }

    private static String cleanName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String base = name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        return base.length() > 255 ? base.substring(0, 255) : base;
    }

    private static String extension(String contentType) {
        return switch (contentType) {
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            default -> "jpg";
        };
    }
}
