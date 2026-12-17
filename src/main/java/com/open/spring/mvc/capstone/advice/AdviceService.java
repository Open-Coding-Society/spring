package com.open.spring.mvc.capstone.advice;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.person.Person;

/**
 * Advice receipts: a mentor who opted in logs advice for a team they mentor, the team names its public
 * repo, and commits that cite "advice #id" (read from GitHub within the hourly budget) or that a team
 * member links by hand become the advice's receipts. Refusals are CallExceptions, answered as {"reason": ...}.
 */
@Service
public class AdviceService {

    static final int MAX_TEXT = 300;
    static final Pattern CITATION = Pattern.compile("(?i)\\badvice\\s*#(\\d{1,9})\\b");
    static final Pattern COMMIT_URL = Pattern.compile(
            "https://github\\.com/([A-Za-z0-9](?:[A-Za-z0-9-]{0,38}))/([A-Za-z0-9._-]{1,100})/commit/([0-9a-f]{7,40})");
    private static final int MESSAGE_CHARS = 200;
    // When GitHub can't be reached, a page waits a minute before trying again.
    private static final int UNREACHABLE_RETRY_SECONDS = 60;

    private final AdviceStore store;
    private final AdviceGitHub gitHub;
    private final AdviceGitHubBudget budget;
    private final AdviceProperties properties;
    private final GroupsJpaRepository groups;
    private final MentorAccess mentors;
    private final Clock clock;

    @Autowired
    public AdviceService(AdviceStore store, AdviceGitHub gitHub, AdviceGitHubBudget budget, AdviceProperties properties,
            GroupsJpaRepository groups, MentorAccess mentors) {
        this(store, gitHub, budget, properties, groups, mentors, Clock.systemUTC());
    }

    public AdviceService(AdviceStore store, AdviceGitHub gitHub, AdviceGitHubBudget budget, AdviceProperties properties,
            GroupsJpaRepository groups, MentorAccess mentors, Clock clock) {
        this.store = store;
        this.gitHub = gitHub;
        this.budget = budget;
        this.properties = properties;
        this.groups = groups;
        this.mentors = mentors;
        this.clock = clock;
    }

    /** The advice numbers a commit message cites, in order, each once. */
    static List<Long> citedAdvice(String message) {
        Set<Long> ids = new LinkedHashSet<>();
        Matcher matcher = CITATION.matcher(message == null ? "" : message);
        while (matcher.find()) {
            ids.add(Long.parseLong(matcher.group(1)));
        }
        return List.copyOf(ids);
    }

    /** PUT /me/opt-in: a mentor turns their advice receipts on or off. */
    public Map<String, Object> optIn(Person mentor, Boolean optIn) {
        CallRoles.requireMentor(mentor);
        boolean on = Boolean.TRUE.equals(optIn);
        store.setOptIn(mentor.getUid(), on, clock.instant());
        return Map.of("optIn", on);
    }

    /** GET ?groupId=: a team's advice with receipts, for its members, its mentors and staff. */
    public Map<String, Object> read(Person viewer, Long groupId) {
        long team = requireReader(viewer, groupId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groupId", team);
        out.put("repo", store.repoOf(team).orElse(null));
        out.put("advice", views(store.adviceFor(team)));
        if (CallRoles.isMentor(viewer)) {
            out.put("optedIn", store.optedIn(viewer.getUid()));
        }
        return out;
    }

    /** POST {groupId, text}: an opted-in mentor's advice to a team they mentor. */
    public Map<String, Object> add(Person mentor, Long groupId, String text) {
        CallRoles.requireMentor(mentor);
        long team = existingGroup(groupId);
        if (!store.optedIn(mentor.getUid())) {
            throw new CallException(HttpStatus.CONFLICT, "NOT_OPTED_IN");
        }
        if (mentors.refusesGroup(mentor, team)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_YOUR_TEAM");
        }
        String clean = text == null ? "" : text.strip();
        if (clean.isEmpty() || clean.length() > MAX_TEXT) {
            throw new CallException(HttpStatus.BAD_REQUEST, "BAD_TEXT");
        }
        long id = store.addAdvice(team, mentor.getUid(), mentor.getName(), clean, clock.instant());
        return view(store.advice(id).orElseThrow());
    }

    /** PUT /repo {groupId, repo}: the team's students or staff name its public repo, owner/name only. */
    public Map<String, Object> setRepo(Person viewer, Long groupId, String repo) {
        long team = existingGroup(groupId);
        if (!CallRoles.isStaff(viewer) && !(CallRoles.isMinor(viewer) && isMember(viewer, team))) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ON_THE_TEAM");
        }
        String clean = repo == null ? "" : repo.strip();
        if (!GitHubCommitsClient.isRepo(clean)) {
            throw new CallException(HttpStatus.BAD_REQUEST, "BAD_REPO");
        }
        store.setRepo(team, clean, viewer.getUid(), clock.instant());
        return Map.of("groupId", team, "repo", clean);
    }

    /**
     * POST /refresh {groupId}: reads the repo's latest commits (from the cache within calls.advice.cache-minutes,
     * else from GitHub within the hourly budget) and links each that cites one of this team's advice.
     */
    public Map<String, Object> refresh(Person viewer, Long groupId) {
        long team = requireReader(viewer, groupId);
        String repo = store.repoOf(team).orElseThrow(() -> new CallException(HttpStatus.CONFLICT, "NO_REPO"));
        List<AdviceGitHub.Commit> commits = budget.cached(repo).orElse(null);
        boolean cached = commits != null;
        if (!cached) {
            try {
                budget.take();
                commits = gitHub.latestCommits(repo, properties.getMaxCommits());
            } catch (AdviceGitHub.Limited e) {
                throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "GITHUB_LIMIT", e.retryAfterSeconds());
            } catch (AdviceGitHub.Unreachable e) {
                throw new CallException(HttpStatus.SERVICE_UNAVAILABLE, "GITHUB_UNREACHABLE", UNREACHABLE_RETRY_SECONDS);
            } catch (AdviceGitHub.NotFound e) {
                throw new CallException(HttpStatus.NOT_FOUND, "REPO_NOT_FOUND");
            }
            budget.remember(repo, commits);
        }
        Map<Long, AdviceStore.Advice> teams = new LinkedHashMap<>();
        store.adviceFor(team).forEach(advice -> teams.put(advice.id(), advice));
        int linked = 0;
        Instant now = clock.instant();
        for (AdviceGitHub.Commit commit : commits) {
            for (long id : citedAdvice(commit.message())) {
                if (teams.containsKey(id) && store.addReceipt(id, commit.sha(), commit.url(), firstLine(commit.message()),
                        commit.author(), commit.committedAt(), null, now)) {
                    linked++;
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groupId", team);
        out.put("repo", repo);
        out.put("cached", cached);
        out.put("linked", linked);
        out.put("checkedAt", now.toString());
        return out;
    }

    /** POST /{id}/receipt {url}: one of the team's students (or staff) links a github.com commit by hand. */
    public Map<String, Object> receipt(Person viewer, long adviceId, String url) {
        AdviceStore.Advice advice = store.advice(adviceId)
                .orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "ADVICE_NOT_FOUND"));
        if (!CallRoles.isStaff(viewer)) {
            if (!CallRoles.isMinor(viewer)) {
                throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_STUDENT");
            }
            if (!isMember(viewer, advice.groupId())) {
                throw new CallException(HttpStatus.FORBIDDEN, "NOT_ON_THE_TEAM");
            }
        }
        Matcher commit = COMMIT_URL.matcher(url == null ? "" : url.strip());
        if (!commit.matches()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "BAD_COMMIT_URL");
        }
        String repo = commit.group(1) + "/" + commit.group(2);
        String teamRepo = store.repoOf(advice.groupId()).orElse(null);
        if (teamRepo != null && !teamRepo.equalsIgnoreCase(repo)) {
            throw new CallException(HttpStatus.BAD_REQUEST, "NOT_TEAM_REPO");
        }
        String sha = commit.group(3);
        store.addReceipt(advice.id(), sha, "https://github.com/" + repo + "/commit/" + sha, null, null, null,
                viewer.getUid(), clock.instant());
        return view(advice);
    }

    private long requireReader(Person viewer, Long groupId) {
        long team = existingGroup(groupId);
        boolean mentorOfTeam = CallRoles.isMentor(viewer) && !mentors.refusesGroup(viewer, team);
        if (!CallRoles.isStaff(viewer) && !mentorOfTeam && !(CallRoles.isMinor(viewer) && isMember(viewer, team))) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ON_THE_TEAM");
        }
        return team;
    }

    private long existingGroup(Long groupId) {
        if (groupId == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "GROUP_REQUIRED");
        }
        if (groups.findById(groupId).isEmpty()) {
            throw new CallException(HttpStatus.NOT_FOUND, "GROUP_NOT_FOUND");
        }
        return groupId;
    }

    private boolean isMember(Person person, long groupId) {
        return groups.findMembersOf(groupId).stream().anyMatch(member -> member != null && person.getId().equals(member.getId()));
    }

    private static String firstLine(String message) {
        String line = message == null ? "" : message.strip().split("\\R", 2)[0];
        return line.length() > MESSAGE_CHARS ? line.substring(0, MESSAGE_CHARS) : line;
    }

    private List<Map<String, Object>> views(List<AdviceStore.Advice> advice) {
        Map<Long, List<AdviceStore.Receipt>> receipts = new LinkedHashMap<>();
        store.receiptsFor(advice.stream().map(AdviceStore.Advice::id).toList())
                .forEach(receipt -> receipts.computeIfAbsent(receipt.adviceId(), key -> new ArrayList<>()).add(receipt));
        return advice.stream().map(item -> view(item, receipts.getOrDefault(item.id(), List.of()))).toList();
    }

    private Map<String, Object> view(AdviceStore.Advice advice) {
        return view(advice, store.receiptsFor(List.of(advice.id())));
    }

    private static Map<String, Object> view(AdviceStore.Advice advice, List<AdviceStore.Receipt> receipts) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", advice.id());
        out.put("groupId", advice.groupId());
        out.put("text", advice.text());
        Map<String, Object> mentor = new LinkedHashMap<>();
        mentor.put("uid", advice.mentorUid());
        mentor.put("name", advice.mentorName());
        out.put("mentor", mentor);
        out.put("createdAt", advice.createdAt().toString());
        out.put("receipts", receipts.stream().map(receipt -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("sha", receipt.sha());
            row.put("url", receipt.url());
            row.put("message", receipt.message());
            row.put("author", receipt.author());
            row.put("committedAt", receipt.committedAt() == null ? null : receipt.committedAt().toString());
            row.put("byHand", receipt.addedByUid() != null);
            return row;
        }).toList());
        return out;
    }
}
