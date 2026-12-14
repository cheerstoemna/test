package com.reverde.incident.entity;

/** What happened to an incident, as shown in its history. */
public enum IncidentEventType {
    REPORTED,
    /** Fire Risk's assessment of the zone when the fire was reported. Shown to officers only. */
    FIRE_RISK_AT_REPORT,
    EDITED,
    VERIFIED,
    CLOSED,
    PHOTO_ADDED,
    PHOTO_REANALYZED,
    ASSESSMENT_ADDED,
    ASSESSMENT_EDITED,
    ASSESSMENT_DELETED
}
