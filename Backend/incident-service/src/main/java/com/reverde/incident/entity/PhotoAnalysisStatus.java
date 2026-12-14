package com.reverde.incident.entity;

/**
 * PENDING: not analysed yet (analytics-service unavailable or model not trained); can be retried.
 * DONE: analytics-service returned a label and confidence.
 * FAILED: analytics-service rejected the image; retrying the same file will not help.
 */
public enum PhotoAnalysisStatus {
    PENDING,
    DONE,
    FAILED
}
