package com.reverde.incident.entity;

/** What happened to an incident, as shown in its history. */
public enum IncidentEventType {
    REPORTED,
    EDITED,
    VERIFIED,
    CLOSED,
    PHOTO_ADDED,
    PHOTO_REANALYZED,
    ASSESSMENT_ADDED,
    ASSESSMENT_EDITED,
    ASSESSMENT_DELETED
}
