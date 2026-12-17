package com.open.spring.mvc.calls.privacy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallTestStore;

/**
 * GET /api/calls/privacy: the data sheet, for anyone, from the OCS pages. It is the file as written, the same
 * for every caller, with no counts and nothing about anyone; a sheet that can't be read is a 503 that says
 * when to try again, never half a sheet.
 */
class CallsPrivacyHttpTest {

    private static final String ORIGIN = "http://localhost:4500";

    private final ObjectMapper json = Jackson2ObjectMapperBuilder.json().build();
    private final CallTestStore store = new CallTestStore();

    @TempDir
    Path folder;

    private MockMvc mvc(Path sheet) {
        return MockMvcBuilders
                .standaloneSetup(new CallsPrivacyApiRestController(store.controller(), new DataInventorySource(sheet)))
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .build();
    }

    private static MockHttpServletRequestBuilder fromPages() {
        return get("/api/calls/privacy").header("Origin", ORIGIN).header("X-Origin", "client");
    }

    private Path sampleSheet() throws Exception {
        Path sheet = folder.resolve("data-inventory.yml");
        Files.writeString(sheet, SampleSheets.withEntry(SampleSheets.ENTRY), StandardCharsets.UTF_8);
        return sheet;
    }

    private static List<String> names(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    void aPageNobodySignedIntoReadsTheWholeSheet() throws Exception {
        MockHttpServletResponse response = mvc(Path.of(DataInventory.FILE)).perform(fromPages())
                .andExpect(status().isOk()).andReturn().getResponse();

        JsonNode sheet = json.readTree(response.getContentAsString());
        DataInventory file = DataInventory.read(Path.of(DataInventory.FILE));
        assertEquals(List.of("version", "updated", "screenRoute", "neverKept", "outsideServices", "entries"), names(sheet),
                "the sheet and nothing else: no counts, nobody's data");
        assertEquals(file.entries().size(), sheet.get("entries").size());
        assertTrue(sheet.get("entries").size() >= 25);
        JsonNode attendance = sheet.get("entries").get(1);
        assertEquals("Attendance", attendance.get("name").asText());
        assertEquals("table", attendance.get("kind").asText());
        assertEquals("calls.attendance-days", attendance.get("setting").asText());
        assertEquals("30", attendance.get("default").asText());
        assertFalse(attendance.has("byDefault"));
        assertFalse(attendance.get("whoCanRead").asText().isBlank());
        assertFalse(attendance.get("howToDelete").asText().isBlank());
        assertEquals("YouTube", sheet.get("outsideServices").get(0).get("name").asText());
    }

    @Test
    void everyoneReadsTheSameSheet() throws Exception {
        store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        MockMvc mvc = mvc(sampleSheet());

        String signedOut = mvc.perform(fromPages()).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String signedIn = mvc.perform(fromPages().principal(CallTestStore.login(store.people.findByUid("ada"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertEquals(signedOut, signedIn);
    }

    @Test
    void aBrowserMayKeepTheAnswerForAWhile() throws Exception {
        String cache = mvc(sampleSheet()).perform(fromPages()).andExpect(status().isOk()).andReturn().getResponse()
                .getHeader("Cache-Control");

        assertNotNull(cache);
        assertTrue(cache.contains("max-age="), cache);
    }

    @Test
    void itAnswersOnlyTheOcsPages() throws Exception {
        String body = mvc(sampleSheet()).perform(get("/api/calls/privacy").header("Origin", "https://elsewhere.example"))
                .andExpect(status().isForbidden()).andReturn().getResponse().getContentAsString();

        assertEquals("origin_rejected", json.readTree(body).get("reason").asText());
    }

    @Test
    void withCallsOffThereIsNoSheet() throws Exception {
        store.properties.setEnabled(false);

        String body = mvc(sampleSheet()).perform(fromPages()).andExpect(status().isNotFound()).andReturn().getResponse()
                .getContentAsString();

        assertEquals("calls_disabled", json.readTree(body).get("reason").asText());
    }

    @Test
    void aSheetThatCantBeReadIsA503ThatSaysWhenToTryAgainAndIsReadOnceItIsBack() throws Exception {
        Path sheet = folder.resolve("data-inventory.yml");
        MockMvc mvc = mvc(sheet);

        MockHttpServletResponse missing = mvc.perform(fromPages()).andExpect(status().isServiceUnavailable()).andReturn().getResponse();
        assertEquals("PRIVACY_SHEET_UNAVAILABLE", json.readTree(missing.getContentAsString()).get("reason").asText());
        assertNotNull(missing.getHeader("Retry-After"));

        Files.writeString(sheet, SampleSheets.withEntry(SampleSheets.ENTRY), StandardCharsets.UTF_8);
        mvc.perform(fromPages()).andExpect(status().isOk());
    }

    @Test
    void aBrokenSheetIsNeverServedHalfRead() throws Exception {
        Path sheet = folder.resolve("data-inventory.yml");
        Files.writeString(sheet, SampleSheets.withEntry(SampleSheets.ENTRY.replace("    retention: A day.\n", "")),
                StandardCharsets.UTF_8);

        String body = mvc(sheet).perform(fromPages()).andExpect(status().isServiceUnavailable()).andReturn().getResponse()
                .getContentAsString();

        assertEquals("PRIVACY_SHEET_UNAVAILABLE", json.readTree(body).get("reason").asText());
    }

    @Test
    void theSheetIsReadOnceAndKept() throws Exception {
        Path sheet = sampleSheet();
        MockMvc mvc = mvc(sheet);
        String first = mvc.perform(fromPages()).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        Files.delete(sheet);

        assertEquals(first, mvc.perform(fromPages()).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
}
