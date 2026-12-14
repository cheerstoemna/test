package com.reverde.auth.dto;

import com.reverde.auth.user.AppUser;
import com.reverde.auth.user.Role;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** Requests and responses of auth-service. */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank(message = "Email is required") @Email(message = "Enter a valid email") String email,
            @NotBlank(message = "Password is required") String password) {}

    public record RegisterRequest(
            @NotBlank(message = "Name is required") @Size(max = 100, message = "Name is at most 100 characters") String name,
            @NotBlank(message = "Email is required") @Email(message = "Enter a valid email") @Size(max = 254) String email,
            @NotBlank(message = "Password is required") @Size(min = 8, max = 72, message = "Password must be 8 to 72 characters") String password) {}

    public record CreateUserRequest(
            @NotBlank(message = "Name is required") @Size(max = 100, message = "Name is at most 100 characters") String name,
            @NotBlank(message = "Email is required") @Email(message = "Enter a valid email") @Size(max = 254) String email,
            @NotBlank(message = "Password is required") @Size(min = 8, max = 72, message = "Password must be 8 to 72 characters") String password,
            @NotNull(message = "Role is required") Role role) {}

    public record RoleRequest(@NotNull(message = "Role is required") Role role) {}

    public record PasswordRequest(
            @NotBlank(message = "Current password is required") String currentPassword,
            @NotBlank(message = "New password is required") @Size(min = 8, max = 72, message = "Password must be 8 to 72 characters") String newPassword) {}

    @Schema(description = "A user account (never includes the password)")
    public record UserResponse(Long id, String name, String email, Role role, Instant createdAt) {
        public static UserResponse of(AppUser user) {
            return new UserResponse(user.getId(), user.getName(), user.getEmail(), user.getRole(), user.getCreatedAt());
        }
    }

    @Schema(description = "Send the token as 'Authorization: Bearer <token>' on protected routes (/incidents/**)")
    public record AuthResponse(String token, Instant expiresAt, UserResponse user) {}
}
