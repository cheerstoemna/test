package com.reverde.incident.security;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Who is calling. The API gateway checks the login token and sends the user as X-User-Id, X-User-Name and
 * X-User-Role (it removes those headers from every client request first, so they cannot be faked through it).
 * A request without them comes from another microservice (Recovery, Biodiversity) through Eureka: it is trusted
 * as before. In production only the gateway is reachable from outside, so only services can call without them.
 */
public record Caller(Long userId, String name, Role role) {

    public enum Role { REPORTER, OFFICER, ADMIN, SERVICE }

    public static final String USER_ID = "X-User-Id";
    public static final String USER_NAME = "X-User-Name";
    public static final String USER_ROLE = "X-User-Role";
    public static final Caller SERVICE = new Caller(null, "service", Role.SERVICE);

    /** The caller of the current HTTP request; SERVICE outside a request (e.g. message listeners). */
    public static Caller current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return from(attributes.getRequest());
        }
        return SERVICE;
    }

    static Caller from(HttpServletRequest request) {
        String id = request.getHeader(USER_ID);
        if (id == null || id.isBlank()) return SERVICE;
        long userId;
        try {
            userId = Long.parseLong(id.trim());
        } catch (NumberFormatException e) {
            return new Caller(-1L, "", Role.REPORTER); // malformed: the fewest rights
        }
        String name = request.getHeader(USER_NAME);
        name = name == null ? "" : URLDecoder.decode(name, StandardCharsets.UTF_8);
        if (name.length() > 100) name = name.substring(0, 100);
        Role role;
        try {
            role = Role.valueOf(String.valueOf(request.getHeader(USER_ROLE)).trim());
        } catch (IllegalArgumentException e) {
            role = Role.REPORTER;
        }
        if (role == Role.SERVICE) role = Role.REPORTER; // only the absence of headers means "service"
        return new Caller(userId, name, role);
    }

    /** Officers, admins and other services can review, verify, close and delete. */
    public boolean canReview() {
        return role != Role.REPORTER;
    }

    public boolean isReporter() {
        return role == Role.REPORTER;
    }
}
