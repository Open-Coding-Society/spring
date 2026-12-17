package com.open.spring.mvc.calls.roomdevice;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.person.Person;

/**
 * The room TV's "tv" feed section: its room by group id or course (never by name, so the board matches
 * events by id), the school's time zone, a count of people and never their names, and the next 03:45 in
 * school time for the morning reload, daylight saving included.
 */
class RoomTvFeedSectionTest {

    private final CallTestStore store = new CallTestStore();
    private final RoomTvFeedSection tv = new RoomTvFeedSection(store.properties, store.presence);

    @SuppressWarnings("unchecked")
    private Map<String, Object> sectionFor(CallRoomEntity room, String now) {
        return (Map<String, Object>) tv.feedFor(room, Instant.parse(now), true).orElseThrow();
    }

    @Test
    void aGroupRoomIsNamedByItsGroupIdWithACountOfPeople() {
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        store.group(12, "Binary Beasts", ada);
        CallRoomEntity room = store.service.openFor(ada, CallContextType.GROUP, "12", null);
        CallParticipant adaInCall = new CallParticipant(CallTestStore.identityOf("ada"), "ada", Set.of("ROLE_STUDENT"));
        store.presence.rememberPass(adaInCall);
        store.presence.joined(room.getRoomName(), "c-ada", adaInCall);

        Map<String, Object> section = sectionFor(room, "2026-11-22T12:00:00Z");

        assertEquals(12L, section.get("groupId"));
        assertEquals(null, section.get("course"));
        assertEquals("America/Los_Angeles", section.get("schoolTimezone"));
        assertEquals("2026-11-23T11:45:00Z", section.get("reloadAt"), "4:00 AM PST has passed 03:45: tomorrow's");
        assertEquals(5, section.get("pollSeconds"));
        assertEquals(1, section.get("peopleCount"));
        assertEquals(false, section.toString().contains("ada"), "a count, never a name");
    }

    @Test
    void aCourseRoomIsNamedByItsCourse() {
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        store.group(20, "CSA", ada);
        CallRoomEntity room = store.service.openFor(ada, CallContextType.COURSE, "CSA", null);

        Map<String, Object> section = sectionFor(room, "2026-11-22T12:00:00Z");

        assertEquals(null, section.get("groupId"));
        assertEquals("CSA", section.get("course"));
    }

    @Test
    void theReloadIsAt345InTheSchoolsZoneThroughDaylightSaving() {
        ZoneId school = ZoneId.of("America/Los_Angeles");
        assertEquals(Instant.parse("2026-11-22T11:45:00Z"), RoomTvFeedSection.nextReload(Instant.parse("2026-11-22T10:00:00Z"), school));
        assertEquals(Instant.parse("2026-03-08T10:45:00Z"), RoomTvFeedSection.nextReload(Instant.parse("2026-03-08T09:00:00Z"), school),
                "03:45 PDT on the morning the clocks go forward");
        assertEquals(Instant.parse("2026-11-23T03:45:00Z"), RoomTvFeedSection.nextReload(Instant.parse("2026-11-22T12:00:00Z"), ZoneId.of("UTC")));
    }

    @Test
    void aSchoolTimeZoneJavaDoesNotKnowReloadsAt345Utc() {
        store.properties.setSchoolTimezone("Not/AZone");
        Person ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        store.group(12, "Binary Beasts", ada);
        CallRoomEntity room = store.service.openFor(ada, CallContextType.GROUP, "12", null);

        Map<String, Object> section = sectionFor(room, "2026-11-22T12:00:00Z");

        assertEquals("UTC", section.get("schoolTimezone"));
        assertEquals("2026-11-23T03:45:00Z", section.get("reloadAt"));
    }
}
