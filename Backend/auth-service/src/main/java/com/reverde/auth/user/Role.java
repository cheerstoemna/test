package com.reverde.auth.user;

/**
 * REPORTER: anyone who signs up; reports fires and follows their own reports.
 * OFFICER: reviews reports (verify, close, photos, damage assessments). Created by an ADMIN only.
 * ADMIN: everything an officer can do, plus managing accounts.
 */
public enum Role {
    REPORTER, OFFICER, ADMIN
}
