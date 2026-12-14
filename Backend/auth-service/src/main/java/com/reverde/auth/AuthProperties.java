package com.reverde.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("reverde.auth")
public record AuthProperties(String jwtSecret, int tokenHours, String adminEmail, String adminPassword) {
    public AuthProperties {
        if (jwtSecret == null || jwtSecret.length() < 32) {
            throw new IllegalStateException("reverde.auth.jwt-secret (JWT_SECRET) must be at least 32 characters");
        }
        if (tokenHours <= 0) tokenHours = 8;
    }
}
