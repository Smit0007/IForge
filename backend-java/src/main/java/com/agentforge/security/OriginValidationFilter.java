package com.agentforge.security;

import com.agentforge.config.CorsProperties;
import com.agentforge.controller.AuthController;
import com.agentforge.exception.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class OriginValidationFilter extends OncePerRequestFilter {

    private static final Set<String> STATE_CHANGING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final Set<String> allowedOrigins;
    private final ObjectMapper objectMapper;

    public OriginValidationFilter(CorsProperties corsProperties, ObjectMapper objectMapper) {
        List<String> configured = corsProperties != null && corsProperties.allowedOrigins() != null
                ? corsProperties.allowedOrigins()
                : List.of("http://localhost:3000");
        this.allowedOrigins = configured.stream()
                .filter(StringUtils::hasText)
                .map(OriginValidationFilter::normalizeOrigin)
                .collect(Collectors.toUnmodifiableSet());
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (!requiresOriginCheck(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        String requestOrigin = extractRequestOrigin(request);
        if (requestOrigin == null || !allowedOrigins.contains(normalizeOrigin(requestOrigin))) {
            writeForbidden(response, request.getRequestURI());
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean requiresOriginCheck(HttpServletRequest request) {
        String method = request.getMethod();
        if (method == null || !STATE_CHANGING_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            return false;
        }

        // Explicit Bearer token auth is not ambient cookie auth and is exempt from CSRF origin guard
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (StringUtils.hasText(authHeader) && authHeader.startsWith("Bearer ")) {
            return false;
        }

        return hasAuthCookie(request);
    }

    private static boolean hasAuthCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        for (Cookie cookie : cookies) {
            String name = cookie.getName();
            if ((AuthController.ACCESS_COOKIE_NAME.equals(name) || AuthController.REFRESH_COOKIE_NAME.equals(name))
                    && StringUtils.hasText(cookie.getValue())) {
                return true;
            }
        }
        return false;
    }

    private static String extractRequestOrigin(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (StringUtils.hasText(origin)) {
            return origin.trim();
        }
        String referer = request.getHeader(HttpHeaders.REFERER);
        if (StringUtils.hasText(referer)) {
            try {
                URI uri = URI.create(referer.trim());
                if (uri.getScheme() == null || uri.getHost() == null) {
                    return null;
                }
                int port = uri.getPort();
                if (port > 0) {
                    return uri.getScheme() + "://" + uri.getHost() + ":" + port;
                }
                return uri.getScheme() + "://" + uri.getHost();
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
        return null;
    }

    private static String normalizeOrigin(String origin) {
        String trimmed = origin.trim().toLowerCase(Locale.ROOT);
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private void writeForbidden(HttpServletResponse response, String path) throws IOException {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(
                response.getOutputStream(),
                ErrorResponse.of(
                        HttpStatus.FORBIDDEN.value(),
                        "CSRF_ORIGIN_MISMATCH",
                        "Cross-origin request denied for cookie-authenticated mutation",
                        path
                )
        );
    }
}
