package com.agentforge.service;

import com.agentforge.dto.AuthDtos.AuthResponse;
import com.agentforge.dto.AuthDtos.LoginRequest;
import com.agentforge.dto.AuthDtos.RefreshTokenRequest;
import com.agentforge.dto.AuthDtos.RegisterRequest;
import com.agentforge.dto.AuthDtos.UserResponse;
import com.agentforge.entity.RefreshToken;
import com.agentforge.entity.Role;
import com.agentforge.entity.User;
import com.agentforge.exception.ConflictException;
import com.agentforge.exception.ResourceNotFoundException;
import com.agentforge.exception.UnauthorizedException;
import com.agentforge.repository.RefreshTokenRepository;
import com.agentforge.repository.UserRepository;
import com.agentforge.security.JwtService;
import com.agentforge.security.UserPrincipal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditLogService auditLogService;
    private final OtpService otpService;

    public AuthService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            AuditLogService auditLogService,
            OtpService otpService
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.auditLogService = auditLogService;
        this.otpService = otpService;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        return register(request, null);
    }

    @Transactional
    public AuthResponse register(RegisterRequest request, String ipAddress) {
        String normalizedEmail = request.email().trim().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new ConflictException("An account with this email already exists");
        }

        User user = new User(
                normalizedEmail,
                request.fullName().trim(),
                passwordEncoder.encode(request.password()),
                Role.USER
        );
        user.setEmailVerified(false);
        user = userRepository.save(user);
        otpService.sendSignupOtp(normalizedEmail);

        AuthResponse response = issueTokens(user, UUID.randomUUID()).response();
        auditLogService.record(
                user.getId(),
                AuditLogService.ACTION_AUTH_REGISTER,
                "USER",
                user.getId().toString(),
                ipAddress,
                "SUCCESS",
                Map.of("email", normalizedEmail)
        );
        return response;
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        return login(request, null);
    }

    @Transactional
    public AuthResponse login(LoginRequest request, String ipAddress) {
        String normalizedEmail = request.email().trim().toLowerCase();
        User user = userRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new UnauthorizedException("Invalid email or password"));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new UnauthorizedException("Invalid email or password");
        }

        AuthResponse response = issueTokens(user, UUID.randomUUID()).response();
        auditLogService.record(
                user.getId(),
                AuditLogService.ACTION_AUTH_LOGIN,
                "USER",
                user.getId().toString(),
                ipAddress,
                "SUCCESS",
                Map.of("email", normalizedEmail)
        );
        return response;
    }

    @Transactional
    public AuthResponse refresh(RefreshTokenRequest request) {
        return refresh(request, null);
    }

    @Transactional
    public AuthResponse refresh(RefreshTokenRequest request, String ipAddress) {
        String token = request.refreshToken();
        if (!jwtService.isValid(token, JwtService.TOKEN_TYPE_REFRESH)) {
            throw new UnauthorizedException("Refresh token is invalid or expired");
        }

        String tokenHash = JwtService.sha256Hex(token);
        RefreshToken existing = refreshTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new UnauthorizedException("Refresh token is invalid or expired"));

        Instant now = Instant.now();
        if (existing.isRevoked()) {
            // Reuse detection: revoke entire token family immediately
            refreshTokenRepository.revokeFamily(existing.getFamilyId(), now);
            auditLogService.record(
                    existing.getUser().getId(),
                    AuditLogService.ACTION_AUTH_REFRESH_REUSE_DETECTED,
                    "REFRESH_TOKEN",
                    existing.getFamilyId().toString(),
                    ipAddress,
                    "FAILURE",
                    Map.of("familyId", existing.getFamilyId().toString())
            );
            throw new UnauthorizedException("Refresh token reuse detected; session revoked");
        }

        if (existing.isExpired(now)) {
            existing.setRevokedAt(now);
            refreshTokenRepository.save(existing);
            throw new UnauthorizedException("Refresh token is invalid or expired");
        }

        UUID userId = jwtService.extractUserId(token);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UnauthorizedException("Account no longer exists"));

        IssuedTokenBundle rotated = issueTokens(user, existing.getFamilyId());
        existing.setRevokedAt(now);
        existing.setReplacedById(rotated.persistedToken().getId());
        refreshTokenRepository.save(existing);

        return rotated.response();
    }

    @Transactional
    public void logout(String refreshToken, UUID actorUserId, String ipAddress) {
        UUID resolvedUserId = actorUserId;
        if (StringUtils.hasText(refreshToken)) {
            String tokenHash = JwtService.sha256Hex(refreshToken);
            Optional<RefreshToken> found = refreshTokenRepository.findByTokenHash(tokenHash);
            if (found.isPresent()) {
                RefreshToken rt = found.get();
                if (resolvedUserId == null) {
                    resolvedUserId = rt.getUser().getId();
                }
                refreshTokenRepository.revokeFamily(rt.getFamilyId(), Instant.now());
            }
        }
        auditLogService.record(
                resolvedUserId,
                AuditLogService.ACTION_AUTH_LOGOUT,
                "USER",
                resolvedUserId != null ? resolvedUserId.toString() : null,
                ipAddress,
                "SUCCESS",
                Map.of("revokedFamily", StringUtils.hasText(refreshToken))
        );
    }

    @Transactional(readOnly = true)
    public UserResponse me(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        return UserResponse.from(user);
    }

    private IssuedTokenBundle issueTokens(User user, UUID familyId) {
        UserPrincipal principal = UserPrincipal.from(user);
        String accessToken = jwtService.generateAccessToken(principal);
        String refreshToken = jwtService.generateRefreshToken(principal);
        UUID jti = jwtService.extractJti(refreshToken);
        Instant expiresAt = jwtService.extractExpiration(refreshToken);

        RefreshToken entity = new RefreshToken(
                user,
                familyId,
                JwtService.sha256Hex(refreshToken),
                jti != null ? jti : UUID.randomUUID(),
                expiresAt
        );
        RefreshToken saved = refreshTokenRepository.save(entity);

        AuthResponse response = AuthResponse.bearer(
                accessToken,
                refreshToken,
                jwtService.getAccessTokenExpirationSeconds(),
                UserResponse.from(user)
        );
        return new IssuedTokenBundle(response, saved);
    }

    private record IssuedTokenBundle(AuthResponse response, RefreshToken persistedToken) {
    }
}
