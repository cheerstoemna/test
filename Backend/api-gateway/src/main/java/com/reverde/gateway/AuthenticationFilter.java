package com.reverde.gateway;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import javax.crypto.SecretKey;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Mono;

/**
 * Login check. On the protected paths (only /incidents/** for now) a request needs a valid token from auth-service,
 * otherwise it is answered 401 here and never reaches the service. With a valid token the user is passed on as
 * X-User-Id, X-User-Name (URL-encoded) and X-User-Role.
 * Those headers are first removed from every request, on every route, so a client can never send its own.
 * Calls between services go through Eureka directly, not through the gateway, so they are not affected.
 */
@Component
public class AuthenticationFilter implements GlobalFilter, Ordered {

    public static final String USER_ID = "X-User-Id";
    public static final String USER_NAME = "X-User-Name";
    public static final String USER_ROLE = "X-User-Role";
    private static final String ISSUER = "reverde-auth";
    private static final Set<String> ROLES = Set.of("REPORTER", "OFFICER", "ADMIN");

    private final SecretKey key;
    private final List<PathPattern> protectedPaths;
    private final List<PathPattern> publicPaths;

    public AuthenticationFilter(AuthSettings settings) {
        if (settings.jwtSecret() == null || settings.jwtSecret().length() < 32) {
            throw new IllegalStateException("reverde.auth.jwt-secret (JWT_SECRET) must be at least 32 characters");
        }
        this.key = Keys.hmacShaKeyFor(settings.jwtSecret().getBytes(StandardCharsets.UTF_8));
        PathPatternParser parser = PathPatternParser.defaultInstance;
        this.protectedPaths = settings.protectedPaths().stream().map(parser::parse).toList();
        this.publicPaths = settings.publicPaths().stream().map(parser::parse).toList();
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        var request = exchange.getRequest();
        PathContainer path = request.getPath().pathWithinApplication();
        Optional<User> user = read(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
        boolean needsLogin = request.getMethod() != HttpMethod.OPTIONS
                && protectedPaths.stream().anyMatch(p -> p.matches(path))
                && publicPaths.stream().noneMatch(p -> p.matches(path));
        if (needsLogin && user.isEmpty()) return unauthorized(exchange);

        return chain.filter(exchange.mutate().request(builder -> builder.headers(headers -> {
            headers.remove(USER_ID);
            headers.remove(USER_NAME);
            headers.remove(USER_ROLE);
            user.ifPresent(u -> {
                headers.set(USER_ID, String.valueOf(u.id()));
                headers.set(USER_NAME, URLEncoder.encode(u.name(), StandardCharsets.UTF_8));
                headers.set(USER_ROLE, u.role());
            });
        })).build());
    }

    /** The user in a valid token, or empty when it is missing, expired, edited or signed with another secret. */
    Optional<User> read(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return Optional.empty();
        try {
            Claims claims = Jwts.parser().verifyWith(key).requireIssuer(ISSUER).build()
                    .parseSignedClaims(authorization.substring(7).trim()).getPayload();
            String role = claims.get("role", String.class);
            String name = claims.get("name", String.class);
            if (!ROLES.contains(role)) return Optional.empty();
            return Optional.of(new User(Long.parseLong(claims.getSubject()), name == null ? "" : name, role));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange) {
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        byte[] body = ("{\"status\":401,\"title\":\"Unauthorized\",\"detail\":\"Log in first: the token is missing or has expired\"}")
                .getBytes(StandardCharsets.UTF_8);
        DataBuffer buffer = response.bufferFactory().wrap(body);
        return response.writeWith(Mono.just(buffer));
    }

    /** Before the routes' own filters (StripPrefix), so the paths above are the public /incidents/... paths. */
    @Override
    public int getOrder() {
        return -1;
    }

    record User(long id, String name, String role) {}

    @ConfigurationProperties("reverde.auth")
    public record AuthSettings(String jwtSecret, List<String> protectedPaths, List<String> publicPaths) {
        public AuthSettings {
            protectedPaths = protectedPaths == null ? List.of() : List.copyOf(protectedPaths);
            publicPaths = publicPaths == null ? List.of() : List.copyOf(publicPaths);
        }
    }

    @Configuration
    @EnableConfigurationProperties(AuthSettings.class)
    static class Settings {
    }
}
