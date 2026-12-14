package com.reverde.incident.dto;

import com.reverde.incident.entity.PhotoAnalysisStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

public record IncidentPhotoResponse(
        Long id,
        Long incidentId,
        String originalName,
        String contentType,
        long sizeBytes,
        @Schema(description = "When the server received the photo") Instant uploadedAt,
        @Schema(description = "When the app says the photo was taken, if it sent it") Instant capturedAt,
        Double captureLatitude,
        Double captureLongitude,
        @Schema(description = "LIVE_CAMERA (in-browser webcam) or FILE (phone camera or picked file)")
        com.reverde.incident.entity.PhotoSource source,
        Analysis analysis,
        @Schema(description = "Camera data found inside the file (EXIF), null until Analytics has read it")
        Camera camera,
        @Schema(description = "Other photos that are the same file or the same picture (re-saved, resized...)")
        List<DuplicateMatch> possibleDuplicates,
        @Schema(description = "Reasons to doubt that the photo was taken at this fire. Hints for the officer, not proof.")
        List<Warning> warnings) {

    public record Camera(
            @Schema(description = "Camera clock time written in the file") String takenAt,
            String make,
            String model,
            Double latitude,
            Double longitude,
            @Schema(description = "False is typical of internet images, screenshots and edited photos") boolean hasCameraData) {}

    public record Warning(
            @Schema(description = "NO_CAPTURE_TIME, TAKEN_LONG_BEFORE_UPLOAD, NO_CAPTURE_LOCATION, TAKEN_FAR_FROM_INCIDENT, "
                    + "NO_CAMERA_DATA, CAMERA_DATE_DIFFERS, CAMERA_GPS_FAR, SAME_PHOTO_ELSEWHERE") String code,
            String message) {}

    public record Analysis(
            PhotoAnalysisStatus status,
            @Schema(description = "FIRE or NO_FIRE (SMOKE if the model has it); null until analysed") String label,
            @Schema(description = "Model confidence 0-1 about the image content, not proof of the incident")
            Double confidence,
            String modelVersion,
            Instant analyzedAt,
            @Schema(description = "Hint for the officer: FIRE_LIKELY, NEEDS_REVIEW, PENDING or FAILED. "
                    + "The officer always decides; nothing is verified automatically.") String review,
            @Schema(description = "Why the analysis is pending or failed") String error) {}

    public record DuplicateMatch(
            Long photoId,
            Long incidentId,
            @Schema(description = "SAME_FILE (identical bytes) or SAME_PICTURE (same look, different file)")
            String match,
            @Schema(description = "Fingerprint difference in bits: 0 identical, 10 or less = same picture")
            int distance) {}
}
