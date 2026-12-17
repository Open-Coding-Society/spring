package com.open.spring.mvc.capstone.handoff;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.capstone.andon.CapstoneTeams;
import com.open.spring.mvc.groups.GroupChatIdentityService.AuthenticatedIdentity;
import com.open.spring.mvc.groups.GroupChatRealtimeService;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.person.Person;

/**
 * A capstone team's handoff and reflections. The team's students (and staff) write the handoff; saving it puts a
 * [[handoff]] line in the team chat, unless the last save was under half an hour ago. Its mentors, its teachers and,
 * once a teacher links it, the team that takes the project on read it. A reflection is a [[reflection]] line in the
 * team chat, its words written as text.
 */
@Service
public class TeamHandoffService {

    static final int FIELD_MAX = 2000;
    static final int LINKS_MAX = 10;
    static final int LINK_MAX = 300;
    static final Duration RECORD_GAP = Duration.ofMinutes(30);
    static final String HANDOFF_RECORD = "[[handoff]]";
    static final String REFLECTION_RECORD = "[[reflection]]";

    private static final Logger logger = LoggerFactory.getLogger(TeamHandoffService.class);

    /** PUT body: the notes, each up to 2000 characters, and up to ten http(s) links. */
    public record HandoffRequest(String works, String next, String gotchas, List<String> links) {}

    private final TeamHandoffRepository handoffs;
    private final CapstoneTeams teams;
    private final GroupChatRealtimeService chats;
    private final Clock clock;

    @Autowired
    public TeamHandoffService(TeamHandoffRepository handoffs, CapstoneTeams teams, GroupChatRealtimeService chats) {
        this(handoffs, teams, chats, Clock.systemUTC());
    }

    public TeamHandoffService(TeamHandoffRepository handoffs, CapstoneTeams teams, GroupChatRealtimeService chats, Clock clock) {
        this.handoffs = handoffs;
        this.teams = teams;
        this.chats = chats;
        this.clock = clock;
    }

    /** GET: the team's handoff and the ones linked to it; the team that inherits it reads the handoff alone. */
    public Map<String, Object> read(Person person, long groupId) {
        Groups team = team(groupId);
        TeamHandoff own = handoffs.find(groupId).orElse(null);
        boolean onTeam = teams.canRead(person, team);
        boolean inherits = !onTeam && own != null && own.inheritedByGroupId() != null
                && teams.team(own.inheritedByGroupId()).map(next -> teams.isMember(person, next)).orElse(false);
        if (!onTeam && !inherits) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ON_TEAM");
        }
        return answer(team, own, onTeam ? handoffs.inheritedBy(groupId) : List.of(), person);
    }

    /** PUT: saves the team's notes. recorded says whether the team chat got a [[handoff]] line. */
    public Map<String, Object> save(Person person, long groupId, HandoffRequest body) {
        Groups team = writable(person, groupId);
        HandoffRequest notes = body == null ? new HandoffRequest(null, null, null, null) : body;
        String works = field(notes.works());
        String next = field(notes.next());
        String gotchas = field(notes.gotchas());
        List<String> links = links(notes.links());
        Instant now = clock.instant();
        Optional<TeamHandoff> before = handoffs.find(groupId);
        handoffs.save(groupId, works, next, gotchas, links, person, now);
        boolean quiet = before.map(saved -> saved.updatedAt().isBefore(now.minus(RECORD_GAP))).orElse(true);
        boolean recorded = quiet && record(groupId, HANDOFF_RECORD, person);
        Map<String, Object> answer = answer(team, handoffs.find(groupId).orElse(null), handoffs.inheritedBy(groupId), person);
        answer.put("recorded", recorded);
        return answer;
    }

    /** POST inherit (staff): links the team's handoff to the team taking the project on; null unlinks it. */
    public Map<String, Object> inherit(Person person, long groupId, Long toGroupId) {
        CallRoles.requireStaff(person);
        Groups team = team(groupId);
        if (handoffs.find(groupId).isEmpty()) {
            throw new CallException(HttpStatus.NOT_FOUND, "NO_HANDOFF");
        }
        if (toGroupId != null) {
            if (toGroupId == groupId) {
                throw new CallException(HttpStatus.BAD_REQUEST, "SAME_TEAM");
            }
            team(toGroupId);
        }
        handoffs.link(groupId, toGroupId, person, clock.instant());
        return answer(team, handoffs.find(groupId).orElse(null), handoffs.inheritedBy(groupId), person);
    }

    /** POST reflection: one person's reflection as a [[reflection]] line in the team chat, written as text. */
    public Map<String, Object> reflect(Person person, long groupId, String text) {
        writable(person, groupId);
        String words = text == null ? "" : text.trim();
        if (words.isEmpty()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "EMPTY_REFLECTION");
        }
        if (words.length() > FIELD_MAX) {
            throw new CallException(HttpStatus.BAD_REQUEST, "REFLECTION_TOO_LONG");
        }
        if (!record(groupId, REFLECTION_RECORD + " " + asText(words), person)) {
            throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "CHAT_UNAVAILABLE");
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("recorded", true);
        return answer;
    }

    private Groups team(long groupId) {
        return teams.team(groupId).orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "TEAM_NOT_FOUND"));
    }

    private Groups writable(Person person, long groupId) {
        Groups team = team(groupId);
        if (!teams.canWrite(person, team)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ON_TEAM");
        }
        return team;
    }

    // Puts a line in the team chat as this person. The chat lives in S3, which can be down: the line is then
    // skipped (logged without its words), never the save that asked for it.
    private boolean record(long groupId, String line, Person person) {
        try {
            chats.publishRecord(groupId, line, new AuthenticatedIdentity(person.getUid(), person.getName()));
            return true;
        } catch (RuntimeException e) {
            logger.warn("Could not add a capstone record to group {}'s chat: {}", groupId, e.getMessage());
            return false;
        }
    }

    private static String field(String value) {
        String text = value == null ? "" : value.trim();
        if (text.length() > FIELD_MAX) {
            throw new CallException(HttpStatus.BAD_REQUEST, "HANDOFF_TOO_LONG");
        }
        return text;
    }

    private static List<String> links(List<String> values) {
        List<String> links = values == null ? List.of()
                : values.stream().map(link -> link == null ? "" : link.trim()).filter(link -> !link.isEmpty()).toList();
        if (links.size() > LINKS_MAX) {
            throw new CallException(HttpStatus.BAD_REQUEST, "TOO_MANY_LINKS");
        }
        links.forEach(TeamHandoffService::checkLink);
        return links;
    }

    // A link is an http or https address with a host, so a page can't be handed a javascript: one.
    private static void checkLink(String link) {
        try {
            URI uri = new URI(link);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (link.length() <= LINK_MAX && (scheme.equals("http") || scheme.equals("https")) && uri.getHost() != null) {
                return;
            }
        } catch (URISyntaxException e) {
            // falls through to the refusal
        }
        throw new CallException(HttpStatus.BAD_REQUEST, "INVALID_LINK");
    }

    // A chat message is HTML, so the person's words go in escaped, their line breaks as <br>.
    private static String asText(String words) {
        return words.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&#39;").replaceAll("\\r?\\n", "<br>");
    }

    private Map<String, Object> answer(Groups team, TeamHandoff own, List<TeamHandoff> linked, Person viewer) {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("groupId", team.getId());
        answer.put("team", team.getName());
        answer.put("canEdit", teams.canWrite(viewer, team));
        answer.put("canLink", CallRoles.isStaff(viewer));
        Map<String, Object> handoff = null;
        if (own != null) {
            handoff = notes(own);
            handoff.put("inheritedBy", own.inheritedByGroupId() == null ? null
                    : teams.team(own.inheritedByGroupId()).map(next -> {
                        Map<String, Object> link = new LinkedHashMap<>();
                        link.put("groupId", next.getId());
                        link.put("team", next.getName());
                        return link;
                    }).orElse(null));
        }
        answer.put("handoff", handoff);
        answer.put("fromLastTeam", linked.stream().flatMap(previous -> teams.team(previous.groupId()).stream().map(source -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("groupId", source.getId());
            entry.put("team", source.getName());
            entry.putAll(notes(previous));
            return entry;
        })).toList());
        return answer;
    }

    private static Map<String, Object> notes(TeamHandoff handoff) {
        Map<String, Object> notes = new LinkedHashMap<>();
        notes.put("works", handoff.works());
        notes.put("next", handoff.next());
        notes.put("gotchas", handoff.gotchas());
        notes.put("links", handoff.links());
        notes.put("updatedBy", handoff.updatedByName());
        notes.put("updatedAt", handoff.updatedAt().toString());
        return notes;
    }
}
