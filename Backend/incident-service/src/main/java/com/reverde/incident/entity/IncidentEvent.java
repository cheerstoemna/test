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

/** One line of an incident's history. Rows are only ever added, never changed. */
@Entity
@Table(name = "incident_events")
public class IncidentEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "incident_id", nullable = false)
    private Long incidentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 32)
    private IncidentEventType type;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "actor_id")
    private Long actorId;

    @Column(name = "actor_name", length = 100)
    private String actorName;

    @Column(name = "actor_role", nullable = false, length = 16)
    private String actorRole;

    @Column(name = "details", length = 500)
    private String details;

    protected IncidentEvent() {
    }

    public IncidentEvent(Long incidentId, IncidentEventType type, Instant occurredAt, Long actorId,
                         String actorName, String actorRole, String details) {
        this.incidentId = incidentId;
        this.type = type;
        this.occurredAt = occurredAt;
        this.actorId = actorId;
        this.actorName = actorName;
        this.actorRole = actorRole;
        this.details = details;
    }

    public Long getId() { return id; }
    public Long getIncidentId() { return incidentId; }
    public IncidentEventType getType() { return type; }
    public Instant getOccurredAt() { return occurredAt; }
    public Long getActorId() { return actorId; }
    public String getActorName() { return actorName; }
    public String getActorRole() { return actorRole; }
    public String getDetails() { return details; }
}
