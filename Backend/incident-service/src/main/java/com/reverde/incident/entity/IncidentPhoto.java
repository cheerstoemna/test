package com.reverde.incident.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A photo attached to an incident. The image itself is a file on disk; this row is its metadata and analysis. */
@Entity
@Table(name = "incident_photos")
public class IncidentPhoto {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "incident_id", nullable = false)
    private Long incidentId;

    /** Random file name on disk, never the uploader's name (avoids path tricks and collisions). */
    @Column(name = "storage_name", nullable = false, length = 100)
    private String storageName;

    @Column(name = "original_name")
    private String originalName;

    @Column(name = "content_type", nullable = false, length = 50)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private Long sizeBytes;

    /** Hash of the exact file bytes: detects the very same file uploaded again. */
    @Column(nullable = false, length = 64)
    private String sha256;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    /** When and where the app says the photo was taken (optional, sent by the app). */
    @Column(name = "captured_at")
    private Instant capturedAt;

    @Column(name = "capture_latitude")
    private Double captureLatitude;

    @Column(name = "capture_longitude")
    private Double captureLongitude;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "capture_source", nullable = false, length = 20)
    private PhotoSource source = PhotoSource.FILE;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "analysis_status", nullable = false, length = 16)
    private PhotoAnalysisStatus analysisStatus = PhotoAnalysisStatus.PENDING;

    @Column(length = 16)
    private String label;

    private Double confidence;

    @Column(name = "model_version", length = 64)
    private String modelVersion;

    @Column(name = "analyzed_at")
    private Instant analyzedAt;

    /** Perceptual hash from analytics-service: detects the same picture even after re-saving or resizing. */
    @Column(length = 16)
    private String fingerprint;

    @Column(name = "analysis_error")
    private String analysisError;

    /** True once analytics-service has read the file's camera data (EXIF), even if it found none. */
    @Column(name = "camera_checked", nullable = false)
    private boolean cameraChecked;

    /** Camera clock time as written in the file, e.g. 2026-12-13T14:20:05 (local unless an offset is given). */
    @Column(name = "camera_taken_at", length = 32)
    private String cameraTakenAt;

    @Column(name = "camera_make", length = 100)
    private String cameraMake;

    @Column(name = "camera_model", length = 100)
    private String cameraModel;

    @Column(name = "camera_latitude")
    private Double cameraLatitude;

    @Column(name = "camera_longitude")
    private Double cameraLongitude;

    public IncidentPhoto() {
    }

    public IncidentPhoto(Long incidentId, String storageName, String originalName, String contentType,
                         long sizeBytes, String sha256, Instant uploadedAt) {
        this.incidentId = incidentId;
        this.storageName = storageName;
        this.originalName = originalName;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.uploadedAt = uploadedAt;
    }

    public Long getId() { return id; }
    public Long getIncidentId() { return incidentId; }
    public String getStorageName() { return storageName; }
    public String getOriginalName() { return originalName; }
    public String getContentType() { return contentType; }
    public Long getSizeBytes() { return sizeBytes; }
    public String getSha256() { return sha256; }
    public Instant getUploadedAt() { return uploadedAt; }
    public Instant getCapturedAt() { return capturedAt; }
    public void setCapturedAt(Instant capturedAt) { this.capturedAt = capturedAt; }
    public Double getCaptureLatitude() { return captureLatitude; }
    public void setCaptureLatitude(Double captureLatitude) { this.captureLatitude = captureLatitude; }
    public Double getCaptureLongitude() { return captureLongitude; }
    public void setCaptureLongitude(Double captureLongitude) { this.captureLongitude = captureLongitude; }
    public PhotoSource getSource() { return source; }
    public void setSource(PhotoSource source) { this.source = source == null ? PhotoSource.FILE : source; }
    public PhotoAnalysisStatus getAnalysisStatus() { return analysisStatus; }
    public String getLabel() { return label; }
    public Double getConfidence() { return confidence; }
    public String getModelVersion() { return modelVersion; }
    public Instant getAnalyzedAt() { return analyzedAt; }
    public String getFingerprint() { return fingerprint; }
    public String getAnalysisError() { return analysisError; }

    public void recordAnalysis(String label, double confidence, String modelVersion, Instant analyzedAt) {
        this.analysisStatus = PhotoAnalysisStatus.DONE;
        this.label = label;
        this.confidence = confidence;
        this.modelVersion = modelVersion;
        this.analyzedAt = analyzedAt;
        this.analysisError = null;
    }

    public void markPending(String reason) {
        this.analysisStatus = PhotoAnalysisStatus.PENDING;
        this.analysisError = truncate(reason);
    }

    public void markFailed(String reason) {
        this.analysisStatus = PhotoAnalysisStatus.FAILED;
        this.analysisError = truncate(reason);
    }

    public void setFingerprint(String fingerprint) { this.fingerprint = fingerprint; }

    public boolean isCameraChecked() { return cameraChecked; }
    public String getCameraTakenAt() { return cameraTakenAt; }
    public String getCameraMake() { return cameraMake; }
    public String getCameraModel() { return cameraModel; }
    public Double getCameraLatitude() { return cameraLatitude; }
    public Double getCameraLongitude() { return cameraLongitude; }

    public void recordCamera(String takenAt, String make, String model, Double latitude, Double longitude) {
        this.cameraChecked = true;
        this.cameraTakenAt = cut(takenAt, 32);
        this.cameraMake = cut(make, 100);
        this.cameraModel = cut(model, 100);
        boolean validPosition = latitude != null && longitude != null
                && latitude >= -90 && latitude <= 90 && longitude >= -180 && longitude <= 180;
        this.cameraLatitude = validPosition ? latitude : null;
        this.cameraLongitude = validPosition ? longitude : null;
    }

    private static String cut(String value, int length) {
        return value == null || value.length() <= length ? value : value.substring(0, length);
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 255 ? value : value.substring(0, 255);
    }
}
