package com.agentforge.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.agentforge.config.JwtProperties;
import com.agentforge.dto.AuthDtos.AuthResponse;
import com.agentforge.dto.AuthDtos.RefreshTokenRequest;
import com.agentforge.entity.AuditLog;
import com.agentforge.entity.RefreshToken;
import com.agentforge.entity.Role;
import com.agentforge.entity.User;
import com.agentforge.exception.UnauthorizedException;
import com.agentforge.repository.AuditLogRepository;
import com.agentforge.repository.RefreshTokenRepository;
import com.agentforge.repository.UserRepository;
import com.agentforge.service.AuditLogService;
import com.agentforge.service.AuthService;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

class JwtServiceTest {

    private JwtService jwtService;
    private UserPrincipal principal;
    private User user;

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties(
                "unit-test-secret-key-at-least-32-bytes-long-123456",
                3_600_000L,
                604_800_000L,
                "agentforge-test"
        );
        jwtService = new JwtService(properties);
        user = new User("test@agentforge.dev", "Test User", "hashed", Role.USER);
        user.setId(UUID.randomUUID());
        principal = UserPrincipal.from(user);
    }

    @Test
    void generatesUniqueJtiForEveryToken() {
        String token1 = jwtService.generateAccessToken(principal);
        String token2 = jwtService.generateAccessToken(principal);
        String refresh1 = jwtService.generateRefreshToken(principal);
        String refresh2 = jwtService.generateRefreshToken(principal);

        UUID jti1 = jwtService.extractJti(token1);
        UUID jti2 = jwtService.extractJti(token2);
        UUID rJti1 = jwtService.extractJti(refresh1);
        UUID rJti2 = jwtService.extractJti(refresh2);

        assertNotNull(jti1);
        assertNotNull(jti2);
        assertNotEquals(jti1, jti2);
        assertNotEquals(rJti1, rJti2);
        assertTrue(jwtService.isValid(token1, JwtService.TOKEN_TYPE_ACCESS));
        assertTrue(jwtService.isValid(refresh1, JwtService.TOKEN_TYPE_REFRESH));
    }

    @Test
    void computesDeterministicSha256HexDigest() {
        String token = jwtService.generateRefreshToken(principal);
        String hash1 = JwtService.sha256Hex(token);
        String hash2 = JwtService.sha256Hex(token);

        assertEquals(64, hash1.length());
        assertEquals(hash1, hash2);
        assertTrue(hash1.matches("[0-9a-f]{64}"));
    }

    @Test
    void rotatesRefreshTokenAndDetectsReuseByRevokingFamily() {
        UserRepository userRepository = mock(UserRepository.class);
        RefreshTokenRepository refreshTokenRepository = mock(RefreshTokenRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        AuditLogRepository auditLogRepository = mock(AuditLogRepository.class);
        AuditLogService auditLogService = new AuditLogService(auditLogRepository);

        AuthService authService = new AuthService(
                userRepository,
                refreshTokenRepository,
                passwordEncoder,
                jwtService,
                auditLogService,
                null
        );

        String originalRefresh = jwtService.generateRefreshToken(principal);
        String originalHash = JwtService.sha256Hex(originalRefresh);
        UUID familyId = UUID.randomUUID();
        RefreshToken storedToken = new RefreshToken(
                user,
                familyId,
                originalHash,
                jwtService.extractJti(originalRefresh),
                jwtService.extractExpiration(originalRefresh)
        );
        storedToken.setId(UUID.randomUUID());

        when(refreshTokenRepository.findByTokenHash(originalHash)).thenReturn(Optional.of(storedToken));
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(inv -> {
            RefreshToken rt = inv.getArgument(0);
            if (rt.getId() == null) {
                rt.setId(UUID.randomUUID());
            }
            return rt;
        });

        // First refresh rotates token and marks original revoked
        AuthResponse rotated = authService.refresh(new RefreshTokenRequest(originalRefresh), "127.0.0.1");
        assertNotNull(rotated.refreshToken());
        assertNotEquals(originalRefresh, rotated.refreshToken());
        assertTrue(storedToken.isRevoked());
        assertNotNull(storedToken.getReplacedById());

        // Presenting the revoked token again triggers reuse detection and revokes the entire family
        assertThrows(
                UnauthorizedException.class,
                () -> authService.refresh(new RefreshTokenRequest(originalRefresh), "127.0.0.1")
        );

        verify(refreshTokenRepository).revokeFamily(eq(familyId), any(Instant.class));
        ArgumentCaptor<AuditLog> logCaptor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(logCaptor.capture());
        AuditLog recorded = logCaptor.getValue();
        assertEquals(user.getId(), recorded.getUserId());
        assertEquals(AuditLogService.ACTION_AUTH_REFRESH_REUSE_DETECTED, recorded.getAction());
        assertEquals("REFRESH_TOKEN", recorded.getResourceType());
        assertEquals(familyId.toString(), recorded.getResourceId());
        assertEquals("FAILURE", recorded.getOutcome());
    }
}
