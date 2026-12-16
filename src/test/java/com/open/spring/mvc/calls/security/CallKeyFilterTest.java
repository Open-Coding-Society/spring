package com.open.spring.mvc.calls.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;

/**
 * The key filter: on exactly the key routes' paths, a valid key in the route's header becomes the
 * route's role; a wrong key is refused with the route's reason before anything else runs; no key
 * leaves the request to the security rules; and no key ever reaches a log.
 */
class CallKeyFilterTest {

    private static final String DISPLAY_KEY = "Q1RzVmJ0b2tlbi1mb3ItYS10di1pbi1yb29tLTEyMzQ1";
    private static final String GUEST_KEY = "Z3Vlc3QtZG9vci1jb2RlLWtleS1mb3ItdGVzdGluZy0x";
    private static final String CAPTIONS_KEY = "caption-bot-key-for-the-test";

    /** A key route over a fixed set of keys, by their hashes, as the real ones keep them. */
    private record Route(Set<String> paths, String role, String header, Map<String, String> principalsByHash,
            Optional<String> disabledReason, String refusedReason) implements CallKeyRoute {
        @Override
        public Optional<String> principalFor(String key) {
            return Optional.ofNullable(principalsByHash.get(CallKeys.hash(key)));
        }
    }

    private boolean displayOff;
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private CallKeyAuthenticationFilter filter() {
        List<CallKeyRoute> routes = new ArrayList<>();
        routes.add(new Route(Set.of("/api/calls/displays/pass", "/api/calls/displays/feed"), CallRoles.DISPLAY,
                CallKeyRoute.BEARER, Map.of(CallKeys.hash(DISPLAY_KEY), "display:7"),
                displayOff ? Optional.of("pairing_disabled") : Optional.empty(), "UNPAIRED"));
        routes.add(new Route(Set.of("/api/calls/guests/mesh/beat"), CallRoles.GUEST, CallKeyRoute.BEARER,
                Map.of(CallKeys.hash(GUEST_KEY), "guest:3"), Optional.empty(), "KEY_NOT_VALID"));
        routes.add(new Route(Set.of("/api/calls/captions/pass"), CallRoles.CAPTIONS, "X-Caption-Bot-Key",
                Map.of(CallKeys.hash(CAPTIONS_KEY), "captions"), Optional.empty(), "KEY_NOT_VALID"));
        return new CallKeyAuthenticationFilter(() -> routes);
    }

    @BeforeEach
    void watchTheLogs() {
        logs.start();
        Logger logger = (Logger) LoggerFactory.getLogger(CallKeyAuthenticationFilter.class);
        logger.setLevel(Level.TRACE);
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(CallKeyAuthenticationFilter.class)).detachAppender(logs);
        SecurityContextHolder.clearContext();
    }

    /** What the rest of the chain saw: the authentication at that point, or null when it never ran. */
    private static final class Seen extends MockFilterChain {
        boolean ran;
        Authentication authentication;

        @Override
        public void doFilter(ServletRequest request, ServletResponse response) {
            ran = true;
            authentication = SecurityContextHolder.getContext().getAuthentication();
        }
    }

    private Seen send(String path, String header, String value, MockHttpServletResponse response) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        if (header != null) {
            request.addHeader(header, value);
        }
        Seen chain = new Seen();
        filter().doFilter(request, response, chain);
        return chain;
    }

    private static Set<String> roles(Authentication authentication) {
        Set<String> out = new java.util.TreeSet<>();
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            out.add(authority.getAuthority());
        }
        return out;
    }

    @Test
    void eachKindOfKeyBecomesItsRole() throws Exception {
        Seen display = send("/api/calls/displays/feed", "Authorization", "Bearer " + DISPLAY_KEY, new MockHttpServletResponse());
        Seen guest = send("/api/calls/guests/mesh/beat", "Authorization", "Bearer " + GUEST_KEY, new MockHttpServletResponse());
        Seen captions = send("/api/calls/captions/pass", "X-Caption-Bot-Key", CAPTIONS_KEY, new MockHttpServletResponse());

        assertEquals("display:7", display.authentication.getName());
        assertEquals(Set.of("ROLE_CALL_DISPLAY"), roles(display.authentication));
        assertEquals("guest:3", guest.authentication.getName());
        assertEquals(Set.of("ROLE_CALL_GUEST"), roles(guest.authentication));
        assertEquals(Set.of("ROLE_CALL_CAPTIONS"), roles(captions.authentication));
    }

    @Test
    void aWrongKeyIsRefusedWithTheRoutesReasonAndNothingElseRuns() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        Seen seen = send("/api/calls/displays/pass", "Authorization", "Bearer " + GUEST_KEY, response);

        assertFalse(seen.ran);
        assertEquals(401, response.getStatus());
        assertEquals("{\"reason\":\"UNPAIRED\"}", response.getContentAsString());
        MockHttpServletResponse captions = new MockHttpServletResponse();
        assertFalse(send("/api/calls/captions/pass", "X-Caption-Bot-Key", DISPLAY_KEY, captions).ran);
        assertEquals("{\"reason\":\"KEY_NOT_VALID\"}", captions.getContentAsString());
    }

    @Test
    void aKeyOnlyCountsOnItsOwnRoutesPaths() throws Exception {
        // A display's key on the guest route, or on a route that takes no key, gets nobody anywhere.
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertFalse(send("/api/calls/guests/mesh/beat", "Authorization", "Bearer " + DISPLAY_KEY, response).ran);
        assertEquals(401, response.getStatus());

        Seen elsewhere = send("/api/calls/relay", "Authorization", "Bearer " + DISPLAY_KEY, new MockHttpServletResponse());
        assertTrue(elsewhere.ran);
        assertNull(elsewhere.authentication);
        Seen prefixed = send("/api/calls/displays/feed/extra", "Authorization", "Bearer " + DISPLAY_KEY,
                new MockHttpServletResponse());
        assertNull(prefixed.authentication, "exact paths only");
    }

    @Test
    void noKeyLeavesTheRequestToTheSecurityRules() throws Exception {
        Seen seen = send("/api/calls/displays/feed", null, null, new MockHttpServletResponse());
        Seen notBearer = send("/api/calls/displays/feed", "Authorization", "Basic abc", new MockHttpServletResponse());

        assertTrue(seen.ran);
        assertNull(seen.authentication);
        assertTrue(notBearer.ran);
        assertNull(notBearer.authentication);
    }

    @Test
    void aRouteThatIsOffAnswersItsReason() throws Exception {
        displayOff = true;
        MockHttpServletResponse response = new MockHttpServletResponse();

        Seen seen = send("/api/calls/displays/pass", "Authorization", "Bearer " + DISPLAY_KEY, response);

        assertFalse(seen.ran);
        assertEquals(404, response.getStatus());
        assertEquals("{\"reason\":\"pairing_disabled\"}", response.getContentAsString());
    }

    @Test
    void keysAreComparedAsHashesInConstantTimeAndNeverLogged() throws Exception {
        assertTrue(CallKeys.matches(CAPTIONS_KEY, CallKeys.hash(CAPTIONS_KEY)));
        assertFalse(CallKeys.matches(CAPTIONS_KEY + "x", CallKeys.hash(CAPTIONS_KEY)));
        assertFalse(CallKeys.matches("", CallKeys.hash(CAPTIONS_KEY)));
        assertFalse(CallKeys.matches(null, CallKeys.hash(CAPTIONS_KEY)));
        assertFalse(CallKeys.matches(CAPTIONS_KEY, null));
        assertEquals(64, CallKeys.hash("anything").length());

        send("/api/calls/displays/pass", "Authorization", "Bearer " + GUEST_KEY, new MockHttpServletResponse());
        send("/api/calls/displays/pass", "Authorization", "Bearer " + DISPLAY_KEY, new MockHttpServletResponse());
        send("/api/calls/captions/pass", "X-Caption-Bot-Key", CAPTIONS_KEY, new MockHttpServletResponse());

        for (ILoggingEvent event : logs.list) {
            for (String key : List.of(DISPLAY_KEY, GUEST_KEY, CAPTIONS_KEY)) {
                assertFalse(event.getFormattedMessage().contains(key), "a key reached the log: " + event.getFormattedMessage());
            }
        }
    }
}
