package com.open.spring.mvc.calls.roomnotes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.TimeZone;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.person.Person;

/**
 * The room TV's notes: off until a school turns them on; a moderator starts them and everyone's page
 * shows it; a presenter's screen is in them only after their OK, and Withdraw keeps it out; the save is
 * refused after a Withdraw and past the limits; who may read and delete a record; and the purge after
 * calls.notes.retention-days, the same in UTC and school time. Real SQL on SQLite.
 */
class CallRoomNotesHttpTest {

    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");
    private static final String STILL = "data:image/png;base64," + Base64.getEncoder().encodeToString(PNG);

    private final ObjectMapper json = new ObjectMapper();
    private final TimeZone zone = TimeZone.getDefault();
    private SingleConnectionDataSource dataSource;
    private InCallTestCall call;
    private CallRoomNotesSettings settings;
    private CallRoomNotesService notes;
    private CallRoomNotesSection section;
    private final java.util.List<String> chatLines = new java.util.ArrayList<>();
    private boolean chatDown;

    private void setUp() {
        call = InCallTestCall.galene();
        dataSource = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        new CallRoomNotesTableInitializer(jdbc, call.store.properties).initialize();
        settings = new CallRoomNotesSettings();
        settings.setEnabled(true);
        CallRoomNotesChat chat = (room, author, recordId, title) -> {
            if (chatDown) {
                throw new IllegalStateException("the chat is down");
            }
            chatLines.add(room.getId() + " " + author.getUid() + " " + CallRoomNotesChat.line(recordId, title));
        };
        notes = new CallRoomNotesService(call.seats, call.store.directory, call.store.rooms, call.store.service,
                new CallRoomNotesStore(jdbc), settings, chat, call.store.scheduler.clock);
        section = new CallRoomNotesSection(notes);
        call.store.with(section);
        call.serve(new CallRoomNotesApiRestController(call.calls(), notes));
        call.joins(call.teacher);
        call.joins(call.ada);
        call.joins(call.niko);
    }

    @AfterEach
    void tearDown() {
        TimeZone.setDefault(zone);
        if (dataSource != null) {
            dataSource.destroy();
        }
    }

    private ResultActions act(Person person, String action) throws Exception {
        return call.send(post("/api/calls/" + call.id() + "/notes/" + action), person);
    }

    private ResultActions save(Person person, String body) throws Exception {
        return call.send(post("/api/calls/" + call.id() + "/notes/save").content(body), person);
    }

    private String stillOf(Person person) {
        return "{\"identity\":\"" + InCallTestCall.identity(person) + "\",\"at\":\"2026-12-17T18:01:00Z\",\"image\":\"" + STILL + "\"}";
    }

    private long savedRecord() throws Exception {
        act(call.teacher, "start").andExpect(status().isOk());
        act(call.ada, "ok").andExpect(status().isOk());
        String answer = save(call.teacher, "{\"headings\":[{\"at\":\"2026-12-17T18:00:00Z\",\"text\":\"Arrays\"}],\"stills\":["
                + stillOf(call.ada) + "]}").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(answer).get("recordId").asLong();
    }

    @Test
    void aModeratorStartsThemAndEveryPageIsTold() throws Exception {
        setUp();
        act(call.ada, "start").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        act(call.teacher, "start").andExpect(status().isOk()).andExpect(jsonPath("$.running").value(true));
        assertEquals(Map.of("running", true, "ok", java.util.List.of()), section.stateFor(call.room).orElseThrow());

        act(call.ada, "ok").andExpect(status().isOk());
        assertEquals(Map.of("running", true, "ok", java.util.List.of(InCallTestCall.identity(call.ada))),
                section.stateFor(call.room).orElseThrow());
        act(call.teacher, "stop").andExpect(status().isOk()).andExpect(jsonPath("$.running").value(false));
        assertTrue(section.stateFor(call.room).isEmpty());
    }

    @Test
    void aSavedRecordPutsItsLineInTheCallsChatAndAChatThatIsDownLosesNothing() throws Exception {
        setUp();
        long recordId = savedRecord();
        String title = call.room.getTitle() == null ? "Call notes" : call.room.getTitle();
        assertEquals(java.util.List.of(call.room.getId() + " " + call.teacher.getUid() + " [[notes|" + recordId + "]] " + title),
                chatLines);
        assertEquals("[[notes|9]] Call notes", CallRoomNotesChat.line(9, "Call [[notes|1]]\nnotes"),
                "a title can't add a marker or a line of its own");

        chatDown = true;
        long second = savedRecord();
        assertTrue(second > recordId, "the record is kept even when its chat line can't be written");
    }

    @Test
    void offUntilASchoolTurnsThemOn() throws Exception {
        setUp();
        settings.setEnabled(false);
        act(call.teacher, "start").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("NOTES_OFF"));
    }

    @Test
    void aSavedRecordHasItsHeadingsAndStills() throws Exception {
        setUp();
        long record = savedRecord();

        call.get("/api/calls/room-notes/" + record, call.niko).andExpect(status().isOk())
                .andExpect(jsonPath("$.stills").value(1))
                .andExpect(jsonPath("$.canDelete").value(false))
                .andExpect(jsonPath("$.markdown").value(org.hamcrest.Matchers.containsString("## Arrays")))
                .andExpect(jsonPath("$.markdown").value(org.hamcrest.Matchers.containsString("(stills/1)")));
        call.get("/api/calls/room-notes/" + record + "/stills/1", call.niko).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(content().bytes(PNG));
        call.get("/api/calls/room-notes/" + record + "/stills/2", call.niko).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("STILL_NOT_FOUND"));
        assertTrue(section.stateFor(call.room).isEmpty(), "saving ends the notes");
    }

    @Test
    void aScreenIsInTheNotesOnlyAfterItsOkAndNeverAfterWithdraw() throws Exception {
        setUp();
        act(call.teacher, "start").andExpect(status().isOk());
        save(call.teacher, "{\"headings\":[],\"stills\":[" + stillOf(call.ada) + "]}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_OKAYED"));
        act(call.ada, "ok").andExpect(status().isOk());
        act(call.ada, "withdraw").andExpect(status().isOk());
        save(call.teacher, "{\"headings\":[],\"stills\":[" + stillOf(call.ada) + "]}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("NOTES_WITHDRAWN"));
        act(call.ada, "ok").andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("NOTES_WITHDRAWN"));
        save(call.teacher, "{\"headings\":[{\"at\":\"2026-12-17T18:00:00Z\",\"text\":\"Loops\"}],\"stills\":[]}")
                .andExpect(status().isOk());
    }

    @Test
    void theLimitsAndOtherRefusals() throws Exception {
        setUp();
        save(call.teacher, "{\"headings\":[],\"stills\":[]}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("NOTES_NOT_RUNNING"));
        act(call.teacher, "start").andExpect(status().isOk());
        act(call.ada, "ok").andExpect(status().isOk());
        save(call.niko, "{\"headings\":[],\"stills\":[]}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MODERATOR"));
        settings.setMaxStills(1);
        save(call.teacher, "{\"headings\":[],\"stills\":[" + stillOf(call.ada) + "," + stillOf(call.ada) + "]}")
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.reason").value("TOO_MANY_STILLS"));
        save(call.teacher, "{\"headings\":[],\"stills\":[{\"identity\":\"" + InCallTestCall.identity(call.ada)
                + "\",\"at\":\"2026-12-17T18:01:00Z\",\"image\":\"data:text/html;base64,PGI+\"}]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("invalid_body"));
        save(call.teacher, "{\"headings\":[{\"text\":\"" + "x".repeat(200) + "\"}],\"stills\":[]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("invalid_body"));
    }

    @Test
    void whoMayReadAndDeleteARecord() throws Exception {
        setUp();
        long record = savedRecord();
        call.get("/api/calls/room-notes/" + record, call.stranger).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_A_MEMBER"));
        call.get("/api/calls/room-notes/" + record + "/stills/1", call.stranger).andExpect(status().isForbidden());
        call.get("/api/calls/room-notes/999", call.teacher).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("NOTES_NOT_FOUND"));
        call.get("/api/calls/room-notes/" + record, call.teacher).andExpect(jsonPath("$.canDelete").value(true));
        call.send(delete("/api/calls/room-notes/" + record), call.ada).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
        call.send(delete("/api/calls/room-notes/" + record), call.teacher).andExpect(status().isNoContent());
        call.get("/api/calls/room-notes/" + record, call.teacher).andExpect(status().isNotFound());
    }

    @Test
    void thePurgeRemovesRecordsPastTheirDaysTheSameInUtcAndSchoolTime() throws Exception {
        for (String timeZone : new String[] {"UTC", "America/Los_Angeles"}) {
            TimeZone.setDefault(TimeZone.getTimeZone(timeZone));
            setUp();
            long old = savedRecord();
            call.store.scheduler.advance(Duration.ofDays(13));
            long recent = savedRecord();
            call.store.scheduler.advance(Duration.ofDays(1).plusMinutes(1));

            assertEquals(1, notes.purge(), timeZone);
            call.get("/api/calls/room-notes/" + old, call.teacher).andExpect(status().isNotFound());
            call.get("/api/calls/room-notes/" + recent, call.teacher).andExpect(status().isOk());
            dataSource.destroy();
        }
    }
}
