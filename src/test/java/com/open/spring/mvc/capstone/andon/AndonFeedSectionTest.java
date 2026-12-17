package com.open.spring.mvc.capstone.andon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRoomEntity;

/**
 * The classroom TV's "andon" feed section: every team of the room's course with its light's colour, once any of
 * them set one today. A TV is read by the whole room, so it holds team names and colours, never a reason or a
 * person's name.
 */
class AndonFeedSectionTest {

    private CapstoneTestTeams school;
    private AndonService andon;
    private AndonFeedSection section;

    @BeforeEach
    void setUp() {
        school = new CapstoneTestTeams();
        new AndonTableInitializer(school.jdbc, school.store.properties).initialize();
        andon = new AndonService(new AndonRepository(school.jdbc), school.teams, new AndonProperties(),
                school.store.properties, school.store.scheduler.clock);
        section = new AndonFeedSection(andon);
    }

    @AfterEach
    void tearDown() {
        school.close();
    }

    private Instant now() {
        return school.store.scheduler.clock.instant();
    }

    // A team as the TV reads it; color is null while the team has set no light today.
    private static Map<String, Object> team(String name, String color, boolean acknowledged) {
        Map<String, Object> team = new LinkedHashMap<>();
        team.put("team", name);
        team.put("color", color);
        team.put("acknowledged", acknowledged);
        return team;
    }

    private static CallRoomEntity room(CallContextType type, String key) {
        return CallRoomEntity.forContext(type, key, "avery");
    }

    @Test
    void itIsNamedAndon() {
        assertEquals("andon", section.name());
    }

    @Test
    void aClassTvListsEveryTeamOfItsCourseByNameWithItsColour() throws Exception {
        andon.set(school.person("ada"), CapstoneTestTeams.COMM, "RED", "login broken");

        Map<?, ?> feed = (Map<?, ?>) section.feedFor(room(CallContextType.COURSE, "CSA"), now(), false).orElseThrow();

        assertEquals(List.of(team("Jarvis3000", null, false), team("OCS Comm and Cap", "RED", false)), feed.get("teams"));
        String json = new ObjectMapper().writeValueAsString(feed);
        assertFalse(json.contains("login broken"), json);
        assertFalse(json.contains("ada"), json);
        assertTrue(json.getBytes().length < section.maxFeedBytes(), json);
    }

    @Test
    void theTeachersOnMyWayShowsAsAcknowledged() {
        andon.set(school.person("ada"), CapstoneTestTeams.COMM, "RED", "");
        andon.acknowledge(school.person("avery"), CapstoneTestTeams.COMM);

        Map<?, ?> feed = (Map<?, ?>) section.feedFor(room(CallContextType.COURSE, "CSA"), now(), false).orElseThrow();

        assertEquals(team("OCS Comm and Cap", "RED", true), ((List<?>) feed.get("teams")).get(1));
    }

    @Test
    void untilATeamSetsALightTodayTheSectionIsAbsent() {
        assertTrue(section.feedFor(room(CallContextType.COURSE, "CSA"), now(), false).isEmpty());

        andon.set(school.person("rory"), CapstoneTestTeams.JARVIS, "GREEN", null);
        assertTrue(section.feedFor(room(CallContextType.COURSE, "CSA"), now(), false).isPresent());

        school.store.scheduler.clock.advance(Duration.ofDays(1));
        assertTrue(section.feedFor(room(CallContextType.COURSE, "CSA"), now(), false).isEmpty());
    }

    @Test
    void teamRoomsDirectMessagesAndUnknownCoursesHaveNone() {
        andon.set(school.person("ada"), CapstoneTestTeams.COMM, "RED", null);

        assertTrue(section.feedFor(room(CallContextType.GROUP, "12"), now(), false).isEmpty());
        assertTrue(section.feedFor(room(CallContextType.DM, "4"), now(), false).isEmpty());
        assertTrue(section.feedFor(room(CallContextType.COURSE, "CSP"), now(), false).isEmpty());
        assertTrue(section.feedFor(room(CallContextType.COURSE, "NOPE"), now(), false).isEmpty());
        assertTrue(section.feedFor(null, now(), false).isEmpty());
    }
}
