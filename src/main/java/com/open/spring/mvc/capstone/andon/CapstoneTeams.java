package com.open.spring.mvc.capstone.andon;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.groups.CapstoneGroupMap;
import com.open.spring.mvc.groups.CourseGroupProperties;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.person.Person;

/**
 * The capstone teams and who may do what in them, for the team pulse and the handoff. A team is a group a capstone
 * project names in data/capstone_groups.json. Its students (and staff) write; its mentors, who are members since
 * they joined through the project's approval, only read: CallRoles.isMinor is false for a mentor. A team is in a
 * course when its group names that course, or when one of its students is in the course's class group.
 */
@Component
public class CapstoneTeams {

    private static final Comparator<Groups> BY_NAME = Comparator.comparing(Groups::getName, String.CASE_INSENSITIVE_ORDER);

    private final GroupsJpaRepository groups;
    private final CapstoneGroupMap map;
    private final CourseGroupProperties courses;

    public CapstoneTeams(GroupsJpaRepository groups, CapstoneGroupMap map, CourseGroupProperties courses) {
        this.groups = groups;
        this.map = map;
        this.courses = courses;
    }

    /** The team with this group id, or empty when the group isn't a capstone team. */
    public Optional<Groups> team(long groupId) {
        return groups.findById(groupId).filter(this::isTeam);
    }

    /** Every capstone team that has a group, by name. */
    public List<Groups> all() {
        return new TreeSet<>(map.all().values()).stream()
                .map(groups::findByName)
                .flatMap(Optional::stream)
                .sorted(BY_NAME)
                .toList();
    }

    /** The teams this person may read: every team for staff, otherwise the teams they are a member of. */
    public List<Groups> of(Person person) {
        if (CallRoles.isStaff(person)) {
            return all();
        }
        return groups.findGroupsByPersonId(person.getId()).stream().filter(this::isTeam).sorted(BY_NAME).toList();
    }

    /** A configured class group's name (CSA) for a course in any case, or empty. */
    public Optional<String> course(String course) {
        if (course == null || course.isBlank()) {
            return Optional.empty();
        }
        String name = course.trim().toUpperCase(Locale.ROOT);
        return courses.getGroupNames().contains(name) ? Optional.of(name) : Optional.empty();
    }

    /** The teams of a course (a name course() gave), by name. */
    public List<Groups> ofCourse(String course) {
        Set<Long> inClass = groups.findByName(course)
                .map(group -> ids(groups.findMembersOf(group.getId())))
                .orElse(Set.of());
        return all().stream()
                .filter(team -> course.equalsIgnoreCase(team.getCourse())
                        || groups.findMembersOf(team.getId()).stream()
                                .anyMatch(member -> CallRoles.isMinor(member) && inClass.contains(member.getId())))
                .toList();
    }

    public boolean isMember(Person person, Groups team) {
        return person != null && person.getId() != null
                && groups.findMembersOf(team.getId()).stream().anyMatch(member -> person.getId().equals(member.getId()));
    }

    /** Staff, or anyone in the team, mentors included. */
    public boolean canRead(Person person, Groups team) {
        return CallRoles.isStaff(person) || isMember(person, team);
    }

    /** Staff, or a student in the team: never a mentor, who reads only. */
    public boolean canWrite(Person person, Groups team) {
        return CallRoles.isStaff(person) || (CallRoles.isMinor(person) && isMember(person, team));
    }

    private boolean isTeam(Groups group) {
        return group != null && group.getName() != null && map.all().containsValue(group.getName());
    }

    private static Set<Long> ids(List<Person> people) {
        return people.stream().map(Person::getId).collect(Collectors.toSet());
    }
}
