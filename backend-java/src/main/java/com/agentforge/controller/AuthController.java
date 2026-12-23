package com.agentforge.controller;

import com.agentforge.config.CookieProperties;
import com.agentforge.config.JwtProperties;
import com.agentforge.dto.AuthDtos.AuthResponse;
import com.agentforge.dto.AuthDtos.LoginRequest;
import com.agentforge.dto.AuthDtos.OtpStatusResponse;
import com.agentforge.dto.AuthDtos.RefreshTokenRequest;
import com.agentforge.dto.AuthDtos.RegisterRequest;
import com.agentforge.dto.AuthDtos.SendOtpRequest;
import com.agentforge.dto.AuthDtos.UserResponse;
import com.agentforge.dto.AuthDtos.VerifyOtpRequest;
import com.agentforge.exception.UnauthorizedException;
import com.agentforge.security.UserPrincipal;
import com.agentforge.service.AuthService;
import com.agentforge.service.OtpService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public static final String ACCESS_COOKIE_NAME = "af_access";
    public static final String REFRESH_COOKIE_NAME = "af_refresh";

    private final AuthService authService;
    private final OtpService otpService;
    private final CookieProperties cookieProperties;
    private final JwtProperties jwtProperties;

    public AuthController(
            AuthService authService,
            OtpService otpService,
            CookieProperties cookieProperties,
            JwtProperties jwtProperties
    ) {
        this.authService = authService;
        this.otpService = otpService;
        this.cookieProperties = cookieProperties;
        this.jwtProperties = jwtProperties;
    }

    @PostMapping("/otp/send")
    public ResponseEntity<OtpStatusResponse> sendOtp(@Valid @RequestBody SendOtpRequest req) {
        OtpService.OtpSendResult result = otpService.sendSignupOtp(req.email());
        return ResponseEntity.ok(new OtpStatusResponse(
                result.email(),
                result.sent(),
                result.verified(),
                result.expiresAt(),
                result.channel()
        ));
    }

    @PostMapping("/otp/verify")
    public ResponseEntity<OtpStatusResponse> verifyOtp(@Valid @RequestBody VerifyOtpRequest req) {
        boolean verified = otpService.verifySignupOtp(req.email(), req.code());
        return ResponseEntity.ok(new OtpStatusResponse(
                req.email().trim().toLowerCase(),
                false,
                verified,
                null,
                null
        ));
    }

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(
            @Valid @RequestBody RegisterRequest req,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        AuthResponse auth = authService.register(req, request.getRemoteAddr());
        addAuthCookies(response, auth);
        return ResponseEntity.status(HttpStatus.CREATED).body(maybeRedactTokens(auth));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(
            @Valid @RequestBody LoginRequest req,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        AuthResponse auth = authService.login(req, request.getRemoteAddr());
        addAuthCookies(response, auth);
        return ResponseEntity.ok(maybeRedactTokens(auth));
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(
            @RequestBody(required = false) RefreshTokenRequest req,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String refreshToken = req != null && StringUtils.hasText(req.refreshToken())
                ? req.refreshToken()
                : extractCookie(request, REFRESH_COOKIE_NAME);
        if (!StringUtils.hasText(refreshToken)) {
            throw new UnauthorizedException("Refresh token is required");
        }
        AuthResponse auth = authService.refresh(new RefreshTokenRequest(refreshToken), request.getRemoteAddr());
        addAuthCookies(response, auth);
        return ResponseEntity.ok(maybeRedactTokens(auth));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @RequestBody(required = false) RefreshTokenRequest req,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        String refreshToken = req != null && StringUtils.hasText(req.refreshToken())
                ? req.refreshToken()
                : extractCookie(request, REFRESH_COOKIE_NAME);
        authService.logout(refreshToken, principal != null ? principal.getId() : null, request.getRemoteAddr());
        clearAuthCookies(response);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public ResponseEntity<UserResponse> currentUser(@AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(authService.me(principal.getId()));
    }

    private void addAuthCookies(HttpServletResponse response, AuthResponse auth) {
        boolean secure = cookieProperties != null && cookieProperties.secure();
        long refreshMaxAgeSeconds = jwtProperties != null
                ? Math.max(60L, jwtProperties.refreshTokenExpirationMs() / 1_000L)
                : Duration.ofDays(7).toSeconds();

        ResponseCookie accessCookie = ResponseCookie.from(ACCESS_COOKIE_NAME, auth.accessToken())
                .httpOnly(true)
                .secure(secure)
                .sameSite("Lax")
                .path("/")
                .maxAge(Duration.ofSeconds(Math.max(1L, auth.expiresInSeconds())))
                .build();

        ResponseCookie refreshCookie = ResponseCookie.from(REFRESH_COOKIE_NAME, auth.refreshToken())
                .httpOnly(true)
                .secure(secure)
                .sameSite("Lax")
                .path("/")
                .maxAge(Duration.ofSeconds(refreshMaxAgeSeconds))
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, accessCookie.toString());
        response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie.toString());
    }

    private void clearAuthCookies(HttpServletResponse response) {
        boolean secure = cookieProperties != null && cookieProperties.secure();

        ResponseCookie clearAccess = ResponseCookie.from(ACCESS_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(secure)
                .sameSite("Lax")
                .path("/")
                .maxAge(Duration.ZERO)
                .build();

        ResponseCookie clearRefresh = ResponseCookie.from(REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(secure)
                .sameSite("Lax")
                .path("/")
                .maxAge(Duration.ZERO)
                .build();

        response.addHeader(HttpHeaders.SET_COOKIE, clearAccess.toString());
        response.addHeader(HttpHeaders.SET_COOKIE, clearRefresh.toString());
    }

    private AuthResponse maybeRedactTokens(AuthResponse auth) {
        if (cookieProperties == null || cookieProperties.includeTokensInBody()) {
            return auth;
        }
        return AuthResponse.bearer(null, null, auth.expiresInSeconds(), auth.user());
    }

    private static String extractCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName()) && StringUtils.hasText(cookie.getValue())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
