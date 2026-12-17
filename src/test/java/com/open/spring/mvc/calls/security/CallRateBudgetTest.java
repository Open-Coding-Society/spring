package com.open.spring.mvc.calls.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.security.RateLimitFilter;

/**
 * Calls against the site's own rate limit (RateLimitFilter: 100 requests a minute per person while
 * few are active, up to 600). A call page sends a lot: the pointer four times a second, code edits,
 * heartbeats. Only the heartbeats may count; the relay, a TV's feed and its pass are exact exempt
 * paths in application.properties, so one person's minute in a mesh call stays far under the limit
 * and twenty TVs behind one school address all get their feed.
 */
class CallRateBudgetTest {

    private static final String EXEMPT_KEY = "security.rate-limit.exempt-paths";

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    /** The site's filter with the exempt paths application.properties gives it. */
    private static RateLimitFilter theSitesFilter() throws IOException {
        Properties properties = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        RateLimitFilter filter = new RateLimitFilter();
        ReflectionTestUtils.setField(filter, "requestsPerMinute", 1000);
        ReflectionTestUtils.setField(filter, "adminRequestsPerMinute", 5000);
        ReflectionTestUtils.setField(filter, "loginRequestsPerMinute", 300);
        ReflectionTestUtils.setField(filter, "exemptPaths", properties.getProperty(EXEMPT_KEY));
        return filter;
    }

    /** Sends one request through the filter: whether it counted against the limit, and whether it got through. */
    private record Sent(boolean counted, boolean through) {}

    private static Sent send(RateLimitFilter filter, String path, String address) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        request.setRemoteAddr(address);
        boolean exempt = Boolean.TRUE.equals(ReflectionTestUtils.invokeMethod(filter, "shouldNotFilter", request));
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return new Sent(!exempt, chain.getRequest() != null && response.getStatus() != 429);
    }

    private static void signIn(String uid, String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(uid, null, List.of(new SimpleGrantedAuthority(role))));
    }

    @Test
    void theRelayTheFeedAndThePassAreExemptAndTheSitesOwnExemptionStays() throws IOException {
        Properties properties = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        List<String> exempt = List.of(properties.getProperty(EXEMPT_KEY).split(","));

        assertEquals("/api/jokes", exempt.get(0), "appended after master's own, never replacing it");
        assertTrue(exempt.containsAll(List.of("/api/calls/displays/feed", "/api/calls/displays/pass", "/api/calls/relay")),
                exempt.toString());
    }

    @Test
    void onePersonsMinuteOfMeshBeatsPointerAndCodeStaysFarUnderTheLimit() throws Exception {
        RateLimitFilter filter = theSitesFilter();
        signIn("ada", "ROLE_STUDENT");
        CallsProperties defaults = new CallsProperties();
        int beatEvery = defaults.getMesh().getHeartbeatSeconds();
        int pointer = defaults.getRelay().getPointerPerSecond();
        int code = defaults.getRelay().getCodePerSecond();
        int counted = 0;
        int sent = 0;

        for (int second = 0; second < 60; second++) {
            if (second % beatEvery == 0) {
                Sent beat = send(filter, "/api/calls/7/mesh/beat", "10.0.0.5");
                counted += beat.counted() ? 1 : 0;
                assertTrue(beat.through());
                sent++;
            }
            for (int i = 0; i < pointer + code; i++) {
                Sent relay = send(filter, "/api/calls/relay", "10.0.0.5");
                counted += relay.counted() ? 1 : 0;
                assertTrue(relay.through());
                sent++;
            }
        }

        assertTrue(sent > 250, "a busy minute: " + sent + " requests");
        assertTrue(counted < 100, counted + " counted, the limit is 100 a minute while few people are active");
        assertTrue(counted < 600 / 2, counted + " counted, half of the busiest limit is 300");
        assertEquals(60 / beatEvery, counted, "only the heartbeats count");
    }

    @Test
    void twentyTvsBehindOneSchoolAddressAllGetTheirFeed() throws Exception {
        RateLimitFilter filter = theSitesFilter();
        int answered = 0;
        int counted = 0;

        // A minute of feed polls every 5 s and pass polls every 2 s from twenty TVs sharing one address.
        for (int second = 0; second < 60; second++) {
            for (int tv = 1; tv <= 20; tv++) {
                signIn("display:" + tv, "ROLE_CALL_DISPLAY");
                for (String path : List.of("/api/calls/displays/feed", "/api/calls/displays/pass")) {
                    if (path.endsWith("feed") ? second % 5 == 0 : second % 2 == 0) {
                        Sent poll = send(filter, path, "198.51.100.20");
                        answered += poll.through() ? 1 : 0;
                        counted += poll.counted() ? 1 : 0;
                    }
                }
            }
        }

        assertEquals(20 * (12 + 30), answered);
        // None counts against the site's limit or makes a TV an active user there; CallDisplayPolls limits each TV.
        assertEquals(0, counted);
    }
}
