package com.open.spring.mvc.calls.quiz;

import java.util.Comparator;
import java.util.Locale;
import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.groups.CourseGroupProperties;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.person.Person;

/**
 * Who is in a class and on which team, for the quiz. A class is a configured class group (CSA, CSP...). A
 * student's team is the first group of theirs, by name, whose course is the class (a capstone team), not
 * the class group itself; everyone else plays as "Class". Teams are all a quiz ever totals.
 */
@Component
public class CallQuizTeams {

    /** The team of a student in no team group. */
    public static final String CLASS = "Class";

    private final GroupsJpaRepository groups;
    private final CourseGroupProperties courses;

    public CallQuizTeams(GroupsJpaRepository groups, CourseGroupProperties courses) {
        this.groups = groups;
        this.courses = courses;
    }

    /** The class's name as configured (upper case), or 404 UNKNOWN_CONTEXT. */
    public String course(String course) {
        String name = course == null ? "" : course.trim().toUpperCase(Locale.ROOT);
        if (!courses.getGroupNames().contains(name)) {
            throw new CallException(HttpStatus.NOT_FOUND, "UNKNOWN_CONTEXT");
        }
        return name;
    }

    /** Staff are in every class; anyone else is in it when they are in its class group. */
    public boolean inClass(Person person, String course) {
        if (CallRoles.isStaff(person)) {
            return true;
        }
        return groups.findByName(course)
                .map(classGroup -> groups.findGroupsByPersonId(person.getId()).stream()
                        .anyMatch(group -> Objects.equals(group.getId(), classGroup.getId())))
                .orElse(false);
    }

    /** 403 NOT_A_MEMBER unless the person is in the class. */
    public void requireInClass(Person person, String course) {
        if (!inClass(person, course)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MEMBER");
        }
    }

    /** The person's team in this class, or "Class". */
    public String teamOf(Person person, String course) {
        if (person == null || person.getId() == null) {
            return CLASS;
        }
        return groups.findGroupsByPersonId(person.getId()).stream()
                .filter(group -> group.getName() != null && group.getCourse() != null)
                .filter(group -> group.getCourse().trim().equalsIgnoreCase(course))
                .filter(group -> !courses.getGroupNames().contains(group.getName().trim().toUpperCase(Locale.ROOT)))
                .map(Groups::getName)
                .min(Comparator.naturalOrder())
                .orElse(CLASS);
    }
}
