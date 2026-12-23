package com.agentforge.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void generatesCorrelationIdWhenMissingAndClearsMdcAfterRequest() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/projects");
        MockHttpServletResponse res = new MockHttpServletResponse();
        final String[] observedInChain = new String[1];

        filter.doFilter(req, res, (request, response) ->
                observedInChain[0] = MDC.get(CorrelationIdFilter.MDC_KEY)
        );

        String headerId = res.getHeader(CorrelationIdFilter.HEADER_NAME);
        assertNotNull(headerId);
        assertFalse(headerId.isBlank());
        assertEquals(headerId, observedInChain[0]);
        UUID.fromString(headerId);
        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }

    @Test
    void propagatesIncomingCorrelationId() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/tasks");
        req.addHeader(CorrelationIdFilter.HEADER_NAME, "req-trace-12345");
        MockHttpServletResponse res = new MockHttpServletResponse();
        final String[] observedInChain = new String[1];

        filter.doFilter(req, res, (request, response) ->
                observedInChain[0] = MDC.get(CorrelationIdFilter.MDC_KEY)
        );

        assertEquals("req-trace-12345", res.getHeader(CorrelationIdFilter.HEADER_NAME));
        assertEquals("req-trace-12345", observedInChain[0]);
        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }

    @Test
    void generatesDistinctIdsForSeparateRequests() throws Exception {
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        MockHttpServletResponse res2 = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("GET", "/a"), res1, new MockFilterChain());
        filter.doFilter(new MockHttpServletRequest("GET", "/b"), res2, new MockFilterChain());

        assertNotEquals(
                res1.getHeader(CorrelationIdFilter.HEADER_NAME),
                res2.getHeader(CorrelationIdFilter.HEADER_NAME)
        );
    }
}
