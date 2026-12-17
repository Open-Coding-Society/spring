package com.open.spring.mvc.calls.pairing;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.groups.CourseGroupProperties;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.person.Person;

/**
 * The rooms a teacher can pair a TV with, read with one query: every class's course room for a supervisor
 * (a moderator who isn't one gets their own classes), then their own groups, by name. A DM has no room
 * display, so it is never listed.
 */
@Component
public class CallDisplayRooms {

    /** A room a TV can be paired with: COURSE rooms are classes, GROUP rooms are teams. */
    public record Room(String contextType, String contextKey, String title) {}

    private final GroupsJpaRepository groups;
    private final CourseGroupProperties courses;
    private final CallPolicySettings policy;

    public CallDisplayRooms(GroupsJpaRepository groups, CourseGroupProperties courses, CallPolicySettings policy) {
        this.groups = groups;
        this.courses = courses;
        this.policy = policy;
    }

    public List<Room> forPerson(Person person) {
        List<Groups> mine = groups.findGroupsByPersonId(person.getId());
        List<String> classes = courses.getGroupNames();
        Set<String> classNames = classes.stream().map(name -> name.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
        boolean supervisor = policy.getSupervisorRoles().stream().anyMatch(person::hasRole);
        Set<String> myClasses = mine.stream().map(group -> upper(group.getName())).filter(classNames::contains)
                .collect(Collectors.toSet());
        List<Room> rooms = new ArrayList<>();
        for (String course : classes) {
            if (supervisor || myClasses.contains(upper(course))) {
                rooms.add(new Room(CallContextType.COURSE.name(), course, course));
            }
        }
        mine.stream()
                .filter(group -> !classNames.contains(upper(group.getName())))
                .sorted(Comparator.comparing(group -> upper(group.getName())))
                .forEach(group -> rooms.add(new Room(CallContextType.GROUP.name(), String.valueOf(group.getId()),
                        group.getName())));
        return rooms;
    }

    private static String upper(String name) {
        return name == null ? "" : name.toUpperCase(Locale.ROOT);
    }
}
