package com.reverde.auth.token;

import com.reverde.auth.AuthProperties;
import com.reverde.auth.user.AppUser;
import com.reverde.auth.user.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * Signs and reads login tokens (JWT). A token says who the user is, their role and when it expires.
 * It is signed with a secret shared only with the gateway, so nobody can forge or edit one.
 */
@Service
public class TokenService {

    public static final String ISSUER = "reverde-auth";

    private final SecretKey key;
    private final Duration lifetime;

    public TokenService(AuthProperties properties) {
        this.key = Keys.hmacShaKeyFor(properties.jwtSecret().getBytes(StandardCharsets.UTF_8));
        this.lifetime = Duration.ofHours(properties.tokenHours());
    }

    public Issued issue(AppUser user) {
        Instant now = Instant.now();
        Instant expires = now.plus(lifetime);
        String token = Jwts.builder()
                .issuer(ISSUER)
                .subject(String.valueOf(user.getId()))
                .claim("name", user.getName())
                .claim("role", user.getRole().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expires))
                .signWith(key)
                .compact();
        return new Issued(token, expires);
    }

    /** The user in a valid token; empty if the token is missing, expired, edited or signed with another secret. */
    public Optional<TokenUser> read(String token) {
        if (token == null || token.isBlank()) return Optional.empty();
        try {
            Claims claims = Jwts.parser().verifyWith(key).requireIssuer(ISSUER).build()
                    .parseSignedClaims(token).getPayload();
            return Optional.of(new TokenUser(Long.valueOf(claims.getSubject()), claims.get("name", String.class),
                    Role.valueOf(claims.get("role", String.class))));
        } catch (JwtException | IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
    }

    public record Issued(String token, Instant expiresAt) {}

    public record TokenUser(Long id, String name, Role role) {}
}
