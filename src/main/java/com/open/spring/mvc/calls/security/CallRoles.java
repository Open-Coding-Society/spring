package com.open.spring.mvc.calls.security;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.springframework.http.HttpStatus;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.person.Person;

/**
 * The roles the calls code names, in one place. Every account starts with ROLE_STUDENT, so a mentor,
 * teacher or guest who also holds it is not a minor. The calls-only roles are never a person's: the key
 * filter (CallKeyAuthenticationFilter) gives ROLE_CALL_DISPLAY to a paired TV's key, ROLE_CALL_GUEST to a
 * guest's key or door code and ROLE_CALL_CAPTIONS to the caption bot's key.
 */
public final class CallRoles {

    public static final String STUDENT = "ROLE_STUDENT";
    public static final String MENTOR = "ROLE_MENTOR";
    public static final String TEACHER = "ROLE_TEACHER";
    public static final String ADMIN = "ROLE_ADMIN";
    /** A guest in a call. CallPolicy treats a guest as supervised whatever calls.policy.supervised-roles says. */
    public static final String GUEST = "ROLE_CALL_GUEST";
    public static final String DISPLAY = "ROLE_CALL_DISPLAY";
    public static final String CAPTIONS = "ROLE_CALL_CAPTIONS";

    private static final List<String> NOT_A_MINOR = List.of(MENTOR, GUEST, TEACHER, ADMIN);

    private CallRoles() {
    }

    public static Set<String> rolesOf(Person person) {
        return person == null || person.getRoles() == null ? Set.of() : Set.copyOf(person.getRoles());
    }

    /** A student who holds none of MENTOR, CALL_GUEST, TEACHER or ADMIN: their name stays among people in the call. */
    public static boolean isMinor(Person person) {
        return isMinor(rolesOf(person));
    }

    public static boolean isMinor(Collection<String> roles) {
        return roles != null && roles.contains(STUDENT) && NOT_A_MINOR.stream().noneMatch(roles::contains);
    }

    public static boolean isStaff(Person person) {
        return isStaff(rolesOf(person));
    }

    public static boolean isStaff(Collection<String> roles) {
        return roles != null && (roles.contains(TEACHER) || roles.contains(ADMIN));
    }

    public static boolean isMentor(Person person) {
        return rolesOf(person).contains(MENTOR);
    }

    /** For a handler only teachers and admins may use: 403 NOT_STAFF otherwise. */
    public static void requireStaff(Person person) {
        if (!isStaff(person)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_STAFF");
        }
    }

    /** For a handler only mentors may use: 403 NOT_A_MENTOR otherwise (a mentor's ROLE_STUDENT changes nothing). */
    public static void requireMentor(Person person) {
        if (!isMentor(person)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MENTOR");
        }
    }
}
