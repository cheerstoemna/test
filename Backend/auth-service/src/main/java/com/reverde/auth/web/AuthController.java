package com.reverde.auth.web;

import com.reverde.auth.dto.AuthDtos.AuthResponse;
import com.reverde.auth.dto.AuthDtos.CreateUserRequest;
import com.reverde.auth.dto.AuthDtos.LoginRequest;
import com.reverde.auth.dto.AuthDtos.PasswordRequest;
import com.reverde.auth.dto.AuthDtos.RegisterRequest;
import com.reverde.auth.dto.AuthDtos.RoleRequest;
import com.reverde.auth.dto.AuthDtos.UserResponse;
import com.reverde.auth.token.TokenService;
import com.reverde.auth.token.TokenService.TokenUser;
import com.reverde.auth.user.AccountService;
import com.reverde.auth.user.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Tag(name = "Accounts", description = "Sign up, log in, and manage officer accounts")
public class AuthController {

    private final AccountService accounts;
    private final TokenService tokens;
    private final int port;

    public AuthController(AccountService accounts, TokenService tokens, @Value("${server.port:8087}") int port) {
        this.accounts = accounts;
        this.tokens = tokens;
        this.port = port;
    }

    @GetMapping("/hello")
    @Operation(summary = "Service status")
    public Map<String, Object> hello() {
        return Map.of("service", "auth-service", "status", "UP", "port", port);
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a reporter account", description = "Always creates a REPORTER. Officers are created by an admin with POST /users.")
    public AuthResponse register(@Valid @RequestBody RegisterRequest request) {
        return accounts.register(request);
    }

    @PostMapping("/login")
    @Operation(summary = "Log in", description = "Returns a token to send as 'Authorization: Bearer <token>'. Wrong email or password: 401.")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return accounts.login(request);
    }

    @GetMapping("/me")
    @SecurityRequirement(name = "bearer")
    @Operation(summary = "The logged-in user")
    public UserResponse me(@Parameter(hidden = true) @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return accounts.me(caller(authorization));
    }

    @PutMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @SecurityRequirement(name = "bearer")
    @Operation(summary = "Change my password")
    public void changePassword(@Parameter(hidden = true) @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                               @Valid @RequestBody PasswordRequest request) {
        accounts.changePassword(caller(authorization), request.currentPassword(), request.newPassword());
    }

    @GetMapping("/users")
    @SecurityRequirement(name = "bearer")
    @Operation(summary = "List accounts (ADMIN)")
    public List<UserResponse> users(@Parameter(hidden = true) @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        admin(authorization);
        return accounts.list();
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirement(name = "bearer")
    @Operation(summary = "Create an account with any role (ADMIN)", description = "How officer accounts are created.")
    public UserResponse createUser(@Parameter(hidden = true) @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                   @Valid @RequestBody CreateUserRequest request) {
        admin(authorization);
        return accounts.create(request);
    }

    @PatchMapping("/users/{id}/role")
    @SecurityRequirement(name = "bearer")
    @Operation(summary = "Change an account's role (ADMIN)", description = "Takes effect at that user's next login. The last ADMIN cannot be demoted.")
    public UserResponse changeRole(@Parameter(hidden = true) @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                   @PathVariable Long id, @Valid @RequestBody RoleRequest request) {
        admin(authorization);
        return accounts.changeRole(id, request.role());
    }

    private TokenUser caller(String authorization) {
        String token = authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7).trim() : null;
        return tokens.read(token).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Log in first: the token is missing or has expired"));
    }

    private void admin(String authorization) {
        if (caller(authorization).role() != Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only an administrator can manage accounts");
        }
    }
}
