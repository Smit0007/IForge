package com.agentforge.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.agentforge.config.CorsProperties;
import com.agentforge.controller.AuthController;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.servlet.http.Cookie;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class OriginValidationFilterTest {

    private ObjectMapper objectMapper;
    private OriginValidationFilter filter;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        CorsProperties corsProperties = new CorsProperties(List.of("http://localhost:3000", "https://app.agentforge.dev"));
        filter = new OriginValidationFilter(corsProperties, objectMapper);
    }

    @Test
    void blocksCrossOriginCookieMutationWith403() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/projects");
        req.setCookies(new Cookie(AuthController.ACCESS_COOKIE_NAME, "access-token-value"));
        req.addHeader("Origin", "https://evil.example.com");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertEquals(403, res.getStatus());
        JsonNode body = objectMapper.readTree(res.getContentAsString());
        assertEquals("CSRF_ORIGIN_MISMATCH", body.get("code").asText());
    }

    @Test
    void blocksCookieMutationWhenOriginAndRefererAreMissing() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("DELETE", "/api/v1/projects/123");
        req.setCookies(new Cookie(AuthController.ACCESS_COOKIE_NAME, "access-token-value"));
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertEquals(403, res.getStatus());
    }

    @Test
    void allowsCookieMutationFromAllowedOrigin() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/projects");
        req.setCookies(new Cookie(AuthController.ACCESS_COOKIE_NAME, "access-token-value"));
        req.addHeader("Origin", "https://app.agentforge.dev");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertEquals(200, res.getStatus());
    }

    @Test
    void allowsCookieMutationFromAllowedRefererWhenOriginAbsent() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("PATCH", "/api/v1/tasks/123");
        req.setCookies(new Cookie(AuthController.ACCESS_COOKIE_NAME, "access-token-value"));
        req.addHeader("Referer", "http://localhost:3000/dashboard/tasks");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertEquals(200, res.getStatus());
    }

    @Test
    void allowsBearerTokenMutationWithoutOrigin() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/projects");
        req.addHeader("Authorization", "Bearer some.jwt.token");
        req.setCookies(new Cookie(AuthController.ACCESS_COOKIE_NAME, "access-token-value"));
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertEquals(200, res.getStatus());
    }

    @Test
    void allowsSafeGetRequestsWithCookie() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/projects");
        req.setCookies(new Cookie(AuthController.ACCESS_COOKIE_NAME, "access-token-value"));
        req.addHeader("Origin", "https://evil.example.com");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertEquals(200, res.getStatus());
    }
}
