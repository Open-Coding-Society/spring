package com.open.spring.mvc.calls.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallDecision;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallPolicy;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.kit.CallMembershipRule;
import com.open.spring.mvc.person.Person;

/**
 * The roles the calls code names: who is a minor, the staff and mentor checks a handler makes (per role,
 * over HTTP, with callmentor holding ROLE_STUDENT as every account does), guests supervised whatever the
 * settings say, and a membership rule's DENY winning over everything.
 */
class CallRolesTest {

    /** A handler that makes the checks, as a calls feature's controller does. */
    @RestController
    static class Checks {
        private final CallTestStore store;

        Checks(CallTestStore store) {
            this.store = store;
        }

        @GetMapping("/api/calls/test/staff")
        String staff(Authentication authentication) {
            CallRoles.requireStaff(store.people.findByUid(authentication.getName()));
            return "ok";
        }

        @GetMapping("/api/calls/test/mentor")
        String mentor(Authentication authentication) {
            CallRoles.requireMentor(store.people.findByUid(authentication.getName()));
            return "ok";
        }
    }

    private final CallTestStore store = new CallTestStore();

    private Person person(String uid, String... roles) {
        return store.person(uid.hashCode() & 0xffff, uid, roles);
    }

    @Test
    void aStudentIsAMinorAndAnAdultWhoAlsoHoldsTheStudentRoleIsNot() {
        assertTrue(CallRoles.isMinor(person("callstudent1", "ROLE_USER", "ROLE_STUDENT")));
        assertFalse(CallRoles.isMinor(person("callmentor", "ROLE_USER", "ROLE_STUDENT", "ROLE_MENTOR")));
        assertFalse(CallRoles.isMinor(person("callteacher", "ROLE_USER", "ROLE_STUDENT", "ROLE_TEACHER")));
        assertFalse(CallRoles.isMinor(person("admin", "ROLE_USER", "ROLE_STUDENT", "ROLE_ADMIN")));
        assertFalse(CallRoles.isMinor(Set.of("ROLE_STUDENT", CallRoles.GUEST)));
        assertFalse(CallRoles.isMinor(person("nobody", "ROLE_USER")), "no student role, no minor");
    }

    @ParameterizedTest
    @CsvSource({
            "callstudent1, ROLE_STUDENT, 403, 403",
            "callmentor, ROLE_STUDENT;ROLE_MENTOR, 403, 200",
            "callteacher, ROLE_STUDENT;ROLE_TEACHER, 200, 403",
            "calladmin, ROLE_STUDENT;ROLE_ADMIN, 200, 403",
    })
    void staffAndMentorChecksPerRole(String uid, String roles, int staff, int mentor) throws Exception {
        Person who = person(uid, ("ROLE_USER;" + roles).split(";"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new Checks(store))
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();

        mvc.perform(get("/api/calls/test/staff").principal(CallTestStore.login(who)))
                .andExpect(status().is(staff));
        mvc.perform(get("/api/calls/test/mentor").principal(CallTestStore.login(who)))
                .andExpect(status().is(mentor));
        if (staff == 403) {
            mvc.perform(get("/api/calls/test/staff").principal(CallTestStore.login(who)))
                    .andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        }
        if (mentor == 403) {
            mvc.perform(get("/api/calls/test/mentor").principal(CallTestStore.login(who)))
                    .andExpect(jsonPath("$.reason").value("NOT_A_MENTOR"));
        }
    }

    @Test
    void aGuestIsSupervisedEvenWhenTheSettingsLeaveGuestsOut() {
        store.policy.setSupervisedRoles(List.of("ROLE_MENTOR")); // no guest role named
        CallParticipant student = new CallParticipant("id-s", "s", Set.of("ROLE_STUDENT"));
        CallParticipant guest = new CallParticipant("id-g", null, Set.of(CallRoles.GUEST));
        CallParticipant teacher = new CallParticipant("id-t", "t", Set.of("ROLE_TEACHER"));

        CallDecision waits = CallPolicy.decide(store.policy, List.of(student), guest, Set.of());
        assertEquals(CallDecision.Outcome.WAIT, waits.outcome());
        assertEquals("WAITING_FOR_SUPERVISOR", waits.reason());
        assertEquals(Set.of("id-g"), CallPolicy.mustPause(store.policy, List.of(student, guest)));
        assertEquals(CallDecision.Outcome.ALLOW, CallPolicy.decide(store.policy, List.of(student, teacher), guest, Set.of()).outcome());
        assertEquals(List.of(CallRoles.GUEST), CallPolicy.namedRoles(store.policy, Set.of(CallRoles.GUEST)),
                "pages label a guest as one");
    }

    @Test
    void aMembershipRulesDenyWinsEvenForATeacher() {
        Person teacher = person("callteacher", "ROLE_USER", "ROLE_TEACHER");
        Person stranger = person("stranger", "ROLE_USER", "ROLE_STUDENT");
        store.group(12, "Team Comet");
        CallRoomEntity room = CallRoomEntity.forContext(CallContextType.GROUP, "12", "callteacher");

        assertTrue(store.service.canJoin(teacher, room));
        assertFalse(store.service.canJoin(stranger, room));

        store.with((CallMembershipRule) (person, r) -> person == stranger ? CallMembershipRule.Vote.ALLOW
                : CallMembershipRule.Vote.ABSTAIN);
        assertTrue(store.service.canJoin(stranger, room), "an ALLOW admits someone the room's own check would not");

        store.with((CallMembershipRule) (person, r) -> CallMembershipRule.Vote.DENY);
        assertFalse(store.service.canJoin(teacher, room), "a DENY wins over a supervisor");
        assertFalse(store.service.canJoin(stranger, room), "and over another rule's ALLOW");
    }

    @Test
    void aMembershipRuleThatFailsRefuses() {
        Person teacher = person("callteacher", "ROLE_USER", "ROLE_TEACHER");
        CallRoomEntity room = CallRoomEntity.forContext(CallContextType.GROUP, "12", "callteacher");
        store.with((CallMembershipRule) (person, r) -> {
            throw new IllegalStateException("database down");
        });

        assertFalse(store.service.canJoin(teacher, room));
    }
}
