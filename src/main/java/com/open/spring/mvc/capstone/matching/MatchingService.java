package com.open.spring.mvc.capstone.matching;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.groups.CapstoneGroupMap;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.groups.MentorRules;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * Match night for one event: mentors rank Capstone teams (by project permalink), a team's students rank mentors
 * (by uid), staff read a stable proposal and confirm pairs through the existing mentor approval. Refusals are
 * CallExceptions, answered as {"reason": ...}.
 */
@Service
public class MatchingService {

    static final Pattern EVENT = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final int MOST_PAIRS = 100;

    private final MatchingStore store;
    private final MatchingProperties properties;
    private final CapstoneGroupMap teams;
    private final GroupsJpaRepository groups;
    private final PersonJpaRepository people;
    private final MatchApprovals approvals;
    private final Clock clock;

    @Autowired
    public MatchingService(MatchingStore store, MatchingProperties properties, CapstoneGroupMap teams,
            GroupsJpaRepository groups, PersonJpaRepository people, MatchApprovals approvals) {
        this(store, properties, teams, groups, people, approvals, Clock.systemUTC());
    }

    public MatchingService(MatchingStore store, MatchingProperties properties, CapstoneGroupMap teams,
            GroupsJpaRepository groups, PersonJpaRepository people, MatchApprovals approvals, Clock clock) {
        this.store = store;
        this.properties = properties;
        this.teams = teams;
        this.groups = groups;
        this.people = people;
        this.approvals = approvals;
        this.clock = clock;
    }

    /** A pair staff confirm. */
    public record PairBody(String project, String mentorUid) {}

    /** GET /candidates: the teams (one per project) and the mentors anyone may rank. */
    public Map<String, Object> candidates(String event) {
        event(event);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("teams", teams.all().entrySet().stream().map(entry -> Map.of("project", entry.getKey(), "team", entry.getValue()))
                .toList());
        out.put("mentors", mentors().stream().map(MatchingService::person).toList());
        out.put("maxRanked", properties.getMaxRanked());
        return out;
    }

    /** PUT /sheet: a mentor's ranking of teams, or a team student's ranking of mentors for their project. */
    public Map<String, Object> saveSheet(Person viewer, String event, String project, List<String> ranking) {
        String slug = event(event);
        MatchingStore.Side side = side(viewer);
        String owner = side == MatchingStore.Side.MENTOR ? viewer.getUid() : teamOf(viewer, project);
        List<String> clean = ranking == null ? List.of() : ranking.stream().map(entry -> entry == null ? "" : entry.strip()).toList();
        if (clean.size() > properties.getMaxRanked()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "TOO_MANY_RANKED");
        }
        if (new HashSet<>(clean).size() != clean.size()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "DUPLICATE_RANKING");
        }
        Set<String> mentorUids = new HashSet<>(mentors().stream().map(Person::getUid).toList());
        for (String entry : clean) {
            if (side == MatchingStore.Side.MENTOR && !teams.all().containsKey(entry)) {
                throw new CallException(HttpStatus.BAD_REQUEST, "UNKNOWN_TEAM");
            }
            if (side == MatchingStore.Side.TEAM && !mentorUids.contains(entry)) {
                throw new CallException(HttpStatus.BAD_REQUEST, "UNKNOWN_MENTOR");
            }
        }
        store.saveSheet(slug, side, owner, clean, viewer.getUid(), clock.instant());
        return sheetView(slug, store.sheet(slug, side, owner).orElseThrow());
    }

    /** GET /sheet: the viewer's own sheet, or their team's. */
    public Map<String, Object> sheet(Person viewer, String event, String project) {
        String slug = event(event);
        MatchingStore.Side side = side(viewer);
        String owner = side == MatchingStore.Side.MENTOR ? viewer.getUid() : teamOf(viewer, project);
        return sheetView(slug, store.sheet(slug, side, owner).orElse(new MatchingStore.Sheet(side, owner, List.of(), null)));
    }

    /** GET /proposal: staff only, the stable match of every sheet sent, with what was confirmed. */
    public Map<String, Object> proposal(Person staff, String event) {
        CallRoles.requireStaff(staff);
        String slug = event(event);
        List<String> projects = List.copyOf(teams.all().keySet());
        List<Person> mentors = mentors();
        Map<String, List<String>> teamRanks = new LinkedHashMap<>();
        Map<String, List<String>> mentorRanks = new LinkedHashMap<>();
        for (MatchingStore.Sheet sheet : store.sheets(slug)) {
            (sheet.side() == MatchingStore.Side.TEAM ? teamRanks : mentorRanks).put(sheet.owner(), sheet.ranking());
        }
        List<StableMatch.Pair> pairs = StableMatch.propose(projects, mentors.stream().map(Person::getUid).toList(), teamRanks,
                mentorRanks, properties.getMentorCapacity());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("event", slug);
        out.put("capacity", properties.getMentorCapacity());
        out.put("pairs", pairs.stream().map(pair -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("project", pair.team());
            row.put("team", teams.all().get(pair.team()));
            row.put("mentor", mentors.stream().filter(mentor -> mentor.getUid().equals(pair.mentor())).findFirst()
                    .map(MatchingService::person).orElse(Map.of("uid", pair.mentor())));
            row.put("teamRank", teamRanks.get(pair.team()).indexOf(pair.mentor()) + 1);
            List<String> mentorsRanking = mentorRanks.get(pair.mentor());
            row.put("mentorRank", mentorsRanking == null ? null : mentorsRanking.indexOf(pair.team()) + 1);
            return row;
        }).toList());
        Set<String> placed = new HashSet<>(pairs.stream().map(StableMatch.Pair::team).toList());
        out.put("unmatched", projects.stream().filter(project -> !placed.contains(project))
                .map(project -> Map.of("project", project, "team", teams.all().get(project), "ranked", teamRanks.containsKey(project)))
                .toList());
        out.put("confirmed", store.confirmed(slug).stream().map(confirmed -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("project", confirmed.project());
            row.put("mentorUid", confirmed.mentorUid());
            row.put("status", confirmed.status());
            row.put("confirmedAt", confirmed.confirmedAt().toString());
            return row;
        }).toList());
        return out;
    }

    /** POST /confirm {pairs}: staff approve each pair through the existing mentor approval; all pairs are checked first. */
    public Map<String, Object> confirm(Person staff, String event, List<PairBody> pairs) {
        CallRoles.requireStaff(staff);
        String slug = event(event);
        if (pairs == null || pairs.isEmpty() || pairs.size() > MOST_PAIRS) {
            throw new CallException(HttpStatus.BAD_REQUEST, "NO_PAIRS");
        }
        Set<String> mentorUids = new HashSet<>(mentors().stream().map(Person::getUid).toList());
        for (PairBody pair : pairs) {
            if (pair == null || !teams.all().containsKey(pair.project())) {
                throw new CallException(HttpStatus.BAD_REQUEST, "UNKNOWN_TEAM");
            }
            if (!mentorUids.contains(pair.mentorUid())) {
                throw new CallException(HttpStatus.BAD_REQUEST, "UNKNOWN_MENTOR");
            }
        }
        List<Map<String, Object>> confirmed = new ArrayList<>();
        for (PairBody pair : pairs) {
            MatchApprovals.Approval approval = approvals.approve(pair.mentorUid(), pair.project(), staff.getUid());
            store.confirm(slug, pair.project(), pair.mentorUid(), staff.getUid(), approval.status(), clock.instant());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("project", pair.project());
            row.put("mentorUid", pair.mentorUid());
            row.put("status", approval.status());
            row.put("group", approval.group());
            row.put("warning", approval.warning());
            confirmed.add(row);
        }
        return Map.of("event", slug, "confirmed", confirmed);
    }

    private List<Person> mentors() {
        return people.findPeopleWithRole(MentorRules.ROLE_MENTOR).stream().filter(MentorRules::isMentor).toList();
    }

    private static MatchingStore.Side side(Person viewer) {
        if (CallRoles.isMentor(viewer)) {
            return MatchingStore.Side.MENTOR;
        }
        if (CallRoles.isMinor(viewer)) {
            return MatchingStore.Side.TEAM;
        }
        throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_PARTICIPANT");
    }

    // The project whose team this student is on, checked against the team's group.
    private String teamOf(Person student, String project) {
        if (project == null || project.isBlank()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "PROJECT_REQUIRED");
        }
        String group = teams.groupFor(project.strip()).orElseThrow(() -> new CallException(HttpStatus.BAD_REQUEST, "UNKNOWN_TEAM"));
        boolean onTeam = groups.findByName(group)
                .map(found -> groups.findMembersOf(found.getId()).stream()
                        .anyMatch(member -> member != null && student.getId().equals(member.getId())))
                .orElse(false);
        if (!onTeam) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ON_THE_TEAM");
        }
        return project.strip();
    }

    private static String event(String event) {
        if (event == null || !EVENT.matcher(event).matches()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "BAD_EVENT");
        }
        return event;
    }

    private static Map<String, Object> sheetView(String event, MatchingStore.Sheet sheet) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("event", event);
        out.put("side", sheet.side().name().toLowerCase());
        out.put("owner", sheet.owner());
        out.put("ranking", sheet.ranking());
        out.put("updatedAt", sheet.updatedAt() == null ? null : sheet.updatedAt().toString());
        return out;
    }

    private static Map<String, Object> person(Person person) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("uid", person.getUid());
        out.put("name", person.getName());
        return out;
    }
}
