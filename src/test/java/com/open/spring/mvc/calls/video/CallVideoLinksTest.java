package com.open.spring.mvc.calls.video;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Every link in calls/video-links.json, the fixture the call page's CallVideo.parse reads too (a
 * byte-identical copy in Pages), so a link Spring refuses is one the page refuses before sending it.
 */
class CallVideoLinksTest {

    private static JsonNode fixture() throws Exception {
        try (InputStream in = CallVideoLinksTest.class.getResourceAsStream("/calls/video-links.json")) {
            return new ObjectMapper().readTree(in);
        }
    }

    @Test
    void everyAllowedLinkGivesItsVideoAndStart() throws Exception {
        List<String> wrong = new ArrayList<>();
        for (JsonNode row : fixture().get("allowed")) {
            Optional<CallVideoLinks.Video> video = CallVideoLinks.parse(row.get("link").asText());
            CallVideoLinks.Video expected = new CallVideoLinks.Video(row.get("id").asText(), row.get("start").asInt());
            if (video.isEmpty() || !video.get().equals(expected)) {
                wrong.add(row.get("link").asText() + " -> " + video);
            }
        }
        assertEquals(List.of(), wrong);
    }

    @Test
    void everyRefusedLinkIsRefused() throws Exception {
        List<String> let = new ArrayList<>();
        for (JsonNode row : fixture().get("refused")) {
            if (CallVideoLinks.parse(row.asText()).isPresent()) {
                let.add(row.asText());
            }
        }
        assertEquals(List.of(), let);
    }

    @Test
    void nothingAndTooLongAreRefused() {
        assertTrue(CallVideoLinks.parse(null).isEmpty());
        assertTrue(CallVideoLinks.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&x=" + "a".repeat(3000)).isEmpty());
    }

    @Test
    void aStartPastADayIsCappedAtADay() {
        assertEquals(86_400, CallVideoLinks.parse("https://youtu.be/dQw4w9WgXcQ?t=999999").orElseThrow().start());
    }
}
