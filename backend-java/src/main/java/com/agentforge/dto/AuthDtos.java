package com.agentforge.dto;

import com.agentforge.entity.Role;
import com.agentforge.entity.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank(message = "Email is required")
            @Email(message = "Email must be valid")
            @Size(max = 255, message = "Email must be at most 255 characters")
            String email,

            @NotBlank(message = "Full name is required")
            @Size(min = 2, max = 255, message = "Full name must be between 2 and 255 characters")
            String fullName,

            @NotBlank(message = "Password is required")
            @Size(min = 8, max = 128, message = "Password must be between 8 and 128 characters")
            String password
    ) {
    }

    public record LoginRequest(
            @NotBlank(message = "Email is required")
            @Email(message = "Email must be valid")
            String email,

            @NotBlank(message = "Password is required")
            String password
    ) {
    }

    public record RefreshTokenRequest(
            @NotBlank(message = "Refresh token is required")
            String refreshToken
    ) {
    }

    public record UserResponse(
            UUID id,
            String email,
            String fullName,
            Role role,
            boolean emailVerified,
            Instant createdAt
    ) {
        public static UserResponse from(User user) {
            return new UserResponse(
                    user.getId(),
                    user.getEmail(),
                    user.getFullName(),
                    user.getRole(),
                    user.isEmailVerified(),
                    user.getCreatedAt()
            );
        }
    }

    public record SendOtpRequest(
            @NotBlank(message = "Email is required")
            @Email(message = "Email must be valid")
            String email
    ) {
    }

    public record VerifyOtpRequest(
            @NotBlank(message = "Email is required")
            @Email(message = "Email must be valid")
            String email,

            @NotBlank(message = "OTP code is required")
            @Size(min = 6, max = 6, message = "OTP must be 6 digits")
            String code
    ) {
    }

    public record OtpStatusResponse(
            String email,
            boolean sent,
            boolean verified,
            Instant expiresAt,
            String channel
    ) {
    }

    public record AuthResponse(
            String accessToken,
            String refreshToken,
            String tokenType,
            long expiresInSeconds,
            UserResponse user
    ) {
        public static AuthResponse bearer(
                String accessToken,
                String refreshToken,
                long expiresInSeconds,
                UserResponse user
        ) {
            return new AuthResponse(accessToken, refreshToken, "Bearer", expiresInSeconds, user);
        }
    }
}
