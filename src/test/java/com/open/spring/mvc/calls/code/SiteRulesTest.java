package com.open.spring.mvc.calls.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallException;

/** Our site on the TV: the sites a room TV may frame, from the fixture the call page's site-rules.js reads too. */
class SiteRulesTest {

    private static JsonNode fixture() throws Exception {
        try (InputStream in = SiteRulesTest.class.getResourceAsStream("/calls/site-urls.json")) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static List<String> extraHosts(JsonNode fixture) {
        List<String> hosts = new ArrayList<>();
        fixture.get("extraHosts").forEach(host -> hosts.add(host.asText()));
        return hosts;
    }

    @Test
    void everyAllowedLinkInTheSharedFixtureIsFramedAsThePageFramesIt() throws Exception {
        JsonNode fixture = fixture();
        for (JsonNode row : fixture.get("allowed")) {
            SiteRules.Site site = SiteRules.check(row.get("link").asText(), extraHosts(fixture))
                    .orElseThrow(() -> new AssertionError("refused " + row.get("link").asText()));
            assertEquals(row.get("url").asText(), site.url(), row.get("link").asText());
            assertEquals(row.get("host").asText(), site.host(), row.get("link").asText());
        }
    }

    @Test
    void everyRefusedLinkInTheSharedFixtureIsSiteNotAllowed() throws Exception {
        JsonNode fixture = fixture();
        for (JsonNode row : fixture.get("refused")) {
            assertTrue(SiteRules.check(row.asText(), extraHosts(fixture)).isEmpty(), "allowed " + row.asText());
        }
        CallException refused = assertThrows(CallException.class, () -> SiteRules.require("https://evil.example/", List.of()));
        assertEquals("SITE_NOT_ALLOWED", refused.getMessage());
    }

    @Test
    void localhostIsFramedOnlyWhenTheSchoolListsIt() {
        assertTrue(SiteRules.check("http://localhost:4600/", List.of()).isEmpty());
        assertTrue(SiteRules.check("http://localhost:4600/", SiteRules.hosts(" localhost:4600 , ")).isPresent());
        assertEquals(List.of("localhost:4600", "demo.school.example"), SiteRules.hosts("localhost:4600,, Demo.School.Example"));
    }
}
