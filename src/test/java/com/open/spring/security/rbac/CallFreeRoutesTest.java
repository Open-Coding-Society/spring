package com.open.spring.security.rbac;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.util.ReflectionTestUtils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.security.CallKeyAuthenticationFilter;
import com.open.spring.security.JwtRequestFilter;
import com.open.spring.security.rbac.ProbeContext.Caller;

import jakarta.servlet.Filter;

/**
 * Calls has exactly five requests anyone may make without an account, across the whole build: a TV
 * opening its pairing code, the public settings, a guest's two door routes and the privacy sheet. This
 * asks the real filter chains about every /api/calls request: each free one that exists answers a caller
 * with no login, nothing else does, a key route lets in only its key's role, and the key filter runs
 * before the login filter.
 */
class CallFreeRoutesTest {

    static final Set<String> FREE = Set.of(
            "POST /api/calls/displays/codes",
            "GET /api/calls/settings/public",
            "POST /api/calls/guests/invite-info",
            "POST /api/calls/guests/join",
            "GET /api/calls/privacy");

    private static ProbeContext context;
    private static List<Probe.Probed> calls;

    @BeforeAll
    static void probeTheCallsRoutes() throws Exception {
        context = ProbeContext.real();
        calls = Probe.run(context, ControllerInventory.scan().stream()
                .filter(handler -> handler.pattern().startsWith("/api/calls"))
                .toList());
    }

    @AfterAll
    static void close() {
        context.close();
    }

    private static Map<Caller, String> answersTo(String request) {
        return calls.stream().filter(probed -> probed.request().equals(request)).findFirst()
                .orElseThrow(() -> new AssertionError(request + " is not a calls route")).answers();
    }

    @Test
    void eachFreeRouteThatExistsAnswersACallerWithNoLogin() {
        Set<String> existing = calls.stream().map(Probe.Probed::request).collect(Collectors.toSet());
        assertTrue(existing.containsAll(Set.of("POST /api/calls/displays/codes", "GET /api/calls/settings/public")));
        for (String free : FREE) {
            if (existing.contains(free)) {
                assertEquals("reached", answersTo(free).get(Caller.ANONYMOUS), free);
            }
        }
    }

    @Test
    void noOtherCallsRequestAnswersACallerWithNoLogin() {
        Set<String> open = calls.stream()
                .filter(probed -> "reached".equals(probed.answers().get(Caller.ANONYMOUS)))
                .map(Probe.Probed::request)
                .filter(request -> !FREE.contains(request))
                .collect(Collectors.toCollection(TreeSet::new));

        assertTrue(open.isEmpty(), "calls requests anyone may make that aren't one of the five: " + open);
    }

    @Test
    void thePolicyFileFreesNoOtherCallsRequest() throws Exception {
        JsonNode file = new ObjectMapper().readTree(Files.readString(Path.of(PolicyFile.PATH), StandardCharsets.UTF_8));
        Set<String> free = new TreeSet<>();
        file.get("free").forEach(request -> {
            if (request.asText().contains(" /api/calls")) {
                free.add(request.asText());
            }
        });

        assertTrue(FREE.containsAll(free), free.toString());
    }

    @Test
    void aTvsKeyRouteLetsInOnlyThePairedTvsRole() {
        for (String request : List.of("POST /api/calls/displays/pass", "POST /api/calls/displays/feed")) {
            Map<Caller, String> answers = answersTo(request);
            for (Map.Entry<Caller, String> answer : answers.entrySet()) {
                assertEquals(answer.getKey() == Caller.CALL_DISPLAY, "reached".equals(answer.getValue()),
                        request + " as " + answer.getKey() + ": " + answer.getValue());
            }
        }
    }

    @Test
    void pairingAndUnpairingAreForStaffOnly() {
        for (String request : List.of("POST /api/calls/displays/claim", "GET /api/calls/displays",
                "PUT /api/calls/displays/{id:\\d+}", "DELETE /api/calls/displays/{id:\\d+}")) {
            Map<Caller, String> answers = answersTo(request);
            for (Map.Entry<Caller, String> answer : answers.entrySet()) {
                boolean staff = answer.getKey() == Caller.TEACHER || answer.getKey() == Caller.ADMIN;
                assertEquals(staff, "reached".equals(answer.getValue()), request + " as " + answer.getKey());
            }
        }
    }

    @Test
    void theKeyFilterRunsBeforeTheLoginFilter() {
        FilterChainProxy chains = (FilterChainProxy) ReflectionTestUtils.getField(context, "chains");
        List<Filter> filters = chains.getFilters("/api/calls/displays/feed");
        int key = -1;
        int login = -1;
        for (int i = 0; i < filters.size(); i++) {
            if (filters.get(i) instanceof CallKeyAuthenticationFilter) {
                key = i;
            }
            if (filters.get(i) instanceof JwtRequestFilter) {
                login = i;
            }
        }

        assertTrue(key >= 0, "the API chain has the key filter");
        assertTrue(key < login, "the key filter runs before the login filter");
    }
}
