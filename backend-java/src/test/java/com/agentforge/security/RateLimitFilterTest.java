package com.agentforge.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.agentforge.config.RateLimitProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RateLimitFilterTest {

    private ObjectMapper objectMapper;
    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        RateLimitProperties props = new RateLimitProperties(true, 60, 2);
        filter = new RateLimitFilter(props, objectMapper);
    }

    @Test
    void allowsRequestsWithinBurstAndRejectsExcessWith429() throws Exception {
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = request("GET", "/api/v1/projects", "10.0.0.1");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }

        MockHttpServletRequest blockedReq = request("GET", "/api/v1/projects", "10.0.0.1");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, new MockFilterChain());

        assertEquals(429, blockedRes.getStatus());
        String retryAfter = blockedRes.getHeader("Retry-After");
        assertNotNull(retryAfter);
        assertTrue(Integer.parseInt(retryAfter) >= 1);

        JsonNode body = objectMapper.readTree(blockedRes.getContentAsString());
        assertEquals("RATE_LIMIT_EXCEEDED", body.get("code").asText());
        assertEquals(429, body.get("status").asInt());
        assertEquals("/api/v1/projects", body.get("path").asText());

        assertEquals(3L, filter.getTotalRequests());
        assertEquals(1L, filter.getRejectedCount());
        assertEquals(1L, filter.getErrorCount());
    }

    @Test
    void ignoresForwardedForWhenRemoteAddrIsNotTrustedProxy() throws Exception {
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = request("GET", "/api/v1/tasks", "198.51.100.5");
            req.addHeader("X-Forwarded-For", "203.0.113." + (i + 1));
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }

        // Spoofed X-Forwarded-For must be ignored because 198.51.100.5 is not in trustedProxies
        MockHttpServletRequest spoofedReq = request("GET", "/api/v1/tasks", "198.51.100.5");
        spoofedReq.addHeader("X-Forwarded-For", "203.0.113.99");
        MockHttpServletResponse spoofedRes = new MockHttpServletResponse();
        filter.doFilter(spoofedReq, spoofedRes, new MockFilterChain());
        assertEquals(429, spoofedRes.getStatus());
    }

    @Test
    void isolatesClientsUsingForwardedForHeaderWhenRemoteAddrIsTrustedProxy() throws Exception {
        RateLimitProperties trustedProps = new RateLimitProperties(true, 60, 2, java.util.List.of("127.0.0.1", "10.0.0.2"));
        RateLimitFilter trustedFilter = new RateLimitFilter(trustedProps, objectMapper);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = request("GET", "/api/v1/tasks", "127.0.0.1");
            req.addHeader("X-Forwarded-For", "203.0.113.10, 10.0.0.2");
            MockHttpServletResponse res = new MockHttpServletResponse();
            trustedFilter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
        }

        MockHttpServletRequest sameClientReq = request("GET", "/api/v1/tasks", "127.0.0.1");
        sameClientReq.addHeader("X-Forwarded-For", "203.0.113.10");
        MockHttpServletResponse sameClientRes = new MockHttpServletResponse();
        trustedFilter.doFilter(sameClientReq, sameClientRes, new MockFilterChain());
        assertEquals(429, sameClientRes.getStatus());

        MockHttpServletRequest otherClientReq = request("GET", "/api/v1/tasks", "127.0.0.1");
        otherClientReq.addHeader("X-Forwarded-For", "203.0.113.20");
        MockHttpServletResponse otherClientRes = new MockHttpServletResponse();
        trustedFilter.doFilter(otherClientReq, otherClientRes, new MockFilterChain());
        assertEquals(200, otherClientRes.getStatus());
    }

    @Test
    void exemptsActuatorAndOptionsRequests() throws Exception {
        for (int i = 0; i < 5; i++) {
            MockHttpServletRequest healthReq = request("GET", "/actuator/health", "10.0.0.9");
            MockHttpServletResponse healthRes = new MockHttpServletResponse();
            filter.doFilter(healthReq, healthRes, new MockFilterChain());
            assertEquals(200, healthRes.getStatus());

            MockHttpServletRequest promReq = request("GET", "/actuator/prometheus", "10.0.0.9");
            MockHttpServletResponse promRes = new MockHttpServletResponse();
            filter.doFilter(promReq, promRes, new MockFilterChain());
            assertEquals(200, promRes.getStatus());

            MockHttpServletRequest optReq = request("OPTIONS", "/api/v1/projects", "10.0.0.9");
            MockHttpServletResponse optRes = new MockHttpServletResponse();
            filter.doFilter(optReq, optRes, new MockFilterChain());
            assertEquals(200, optRes.getStatus());
        }

        assertEquals(0L, filter.getTotalRequests());
        assertEquals(0L, filter.getRejectedCount());
    }

    private static MockHttpServletRequest request(String method, String uri, String remoteAddr) {
        MockHttpServletRequest req = new MockHttpServletRequest(method, uri);
        req.setRemoteAddr(remoteAddr);
        return req;
    }
}
