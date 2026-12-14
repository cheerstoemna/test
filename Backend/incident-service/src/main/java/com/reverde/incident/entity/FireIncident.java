package com.reverde.incident.entity;

import java.time.LocalDate;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "fire_incidents")
public class FireIncident {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Forest zones belong to forest-biodiversity-service, so reference them by ID.
    @Column(name = "forest_zone_id", nullable = false)
    private Long forestZoneId;

    @Column(name = "fire_date", nullable = false)
    private LocalDate fireDate;

    @Column(nullable = false)
    private Double latitude;

    @Column(nullable = false)
    private Double longitude;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 16)
    private IncidentStatus status = IncidentStatus.REPORTED;

    /** auth-service id of the user who reported it; null for reports made before login existed. */
    @Column(name = "reported_by")
    private Long reportedBy;

    @Column(name = "reporter_name", length = 100)
    private String reporterName;

    public FireIncident() {
    }

    public FireIncident(Long forestZoneId, LocalDate fireDate, Double latitude, Double longitude) {
        this.forestZoneId = forestZoneId;
        this.fireDate = fireDate;
        this.latitude = latitude;
        this.longitude = longitude;
    }

    public Long getId() {
        return id;
    }

    public Long getReportedBy() {
        return reportedBy;
    }

    public void setReportedBy(Long reportedBy) {
        this.reportedBy = reportedBy;
    }

    public String getReporterName() {
        return reporterName;
    }

    public void setReporterName(String reporterName) {
        this.reporterName = reporterName;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getForestZoneId() {
        return forestZoneId;
    }

    public void setForestZoneId(Long forestZoneId) {
        this.forestZoneId = forestZoneId;
    }

    public LocalDate getFireDate() {
        return fireDate;
    }

    public void setFireDate(LocalDate fireDate) {
        this.fireDate = fireDate;
    }

    public Double getLatitude() {
        return latitude;
    }

    public void setLatitude(Double latitude) {
        this.latitude = latitude;
    }

    public Double getLongitude() {
        return longitude;
    }

    public void setLongitude(Double longitude) {
        this.longitude = longitude;
    }

    public IncidentStatus getStatus() {
        return status;
    }

    public void setStatus(IncidentStatus status) {
        this.status = status;
    }
}
