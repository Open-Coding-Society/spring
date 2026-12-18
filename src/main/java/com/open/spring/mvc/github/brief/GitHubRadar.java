package com.open.spring.mvc.github.brief;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.capstone.andon.CapstoneTeams;
import com.open.spring.mvc.github.GitHubBudget;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubData;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubRepoRef;
import com.open.spring.mvc.github.GitHubTeamRepos;
import com.open.spring.mvc.groups.CourseGroupProperties;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.person.Person;

/**
 * The mentor lounge's Waiting on you (docs/github-loop.md): the open pull requests in the repos of a mentor's
 * approved teams (staff: the teams of the courses whose class groups they are in, or every team when they are in
 * none) that ask someone for a review or carry calls.github.review-label, oldest first. One open-pulls read per repo
 * and one check-runs read per listed pull request, all through the kit's cache. Which rows ask this mentor is the
 * page's choice, by a GitHub login it keeps in the browser, so no login is sent here.
 */
@Component
public class GitHubRadar {

    static final int MOST_REPOS = 24;
    static final int MOST_ROWS = 20;
    private static final int MOST_PULLS = 100;

    /** The radar as GET /api/github/radar answers it. unread counts the repos GitHub couldn't be asked about now. */
    public record Radar(String label, int refreshMinutes, boolean live, String asOf, boolean stale, int unread, List<Row> rows) {
    }

    /** One pull request: its team, the reviewers it asks for, whether it carries the label, and its checks (or null). */
    public record Row(long groupId, String team, String repo, int number, String title, String url, String createdAt,
            int days, List<String> reviewers, boolean labelled, GitHubBriefBuilder.CheckState checks) {
    }

    private record Team(long groupId, String name, GitHubRepoRef repo) {
    }

    // A row before its checks are read: where its head is.
    private record Candidate(Row row, GitHubRepoRef repo, String headSha) {
    }

    private final GitHubReader reader;
    private final GitHubBudget budget;
    private final GitHubTeamRepos repos;
    private final CapstoneTeams teams;
    private final MentorAccess mentors;
    private final GroupsJpaRepository groups;
    private final CourseGroupProperties courses;
    private final GitHubBriefProperties properties;
    private final Clock clock;

    @Autowired
    public GitHubRadar(GitHubReader reader, GitHubBudget budget, GitHubTeamRepos repos, CapstoneTeams teams,
            MentorAccess mentors, GroupsJpaRepository groups, CourseGroupProperties courses, GitHubBriefProperties properties) {
        this(reader, budget, repos, teams, mentors, groups, courses, properties, Clock.systemUTC());
    }

    public GitHubRadar(GitHubReader reader, GitHubBudget budget, GitHubTeamRepos repos, CapstoneTeams teams,
            MentorAccess mentors, GroupsJpaRepository groups, CourseGroupProperties courses, GitHubBriefProperties properties,
            Clock clock) {
        this.reader = reader;
        this.budget = budget;
        this.repos = repos;
        this.teams = teams;
        this.mentors = mentors;
        this.groups = groups;
        this.courses = courses;
        this.properties = properties;
        this.clock = clock;
    }

    /** The radar for a mentor or staff; anyone else is 403 NOT_A_MENTOR. */
    public Radar read(Person viewer, Priority priority) {
        List<Groups> watched = watched(viewer);
        if (!reader.on()) {
            throw new GitHubException(GitHubException.Code.OFF);
        }
        String label = properties.getReviewLabel().toLowerCase(Locale.ROOT);
        Instant now = clock.instant();
        List<Instant> times = new ArrayList<>();
        boolean stale = false;
        int unread = 0;
        List<Candidate> candidates = new ArrayList<>();
        for (Team team : withRepos(watched)) {
            List<GitHubData.Pull> pulls;
            try {
                var answer = reader.pulls(team.repo(), "open", "created", MOST_PULLS, priority);
                pulls = answer.value();
                times.add(answer.asOf());
            } catch (GitHubException refusal) {
                Optional<List<GitHubData.Pull>> copy = copyOf(refusal);
                if (copy.isEmpty()) {
                    unread++;
                    continue;
                }
                pulls = copy.get();
                stale = true;
                if (refusal.getAsOf() != null) {
                    times.add(refusal.getAsOf());
                }
            }
            for (GitHubData.Pull pull : pulls) {
                boolean labelled = pull.labels() != null
                        && pull.labels().stream().anyMatch(name -> name != null && name.toLowerCase(Locale.ROOT).equals(label));
                List<String> reviewers = pull.requestedReviewers() == null ? List.of() : pull.requestedReviewers();
                if (!"open".equals(pull.state()) || pull.draft() || pull.createdAt() == null || (!labelled && reviewers.isEmpty())) {
                    continue;
                }
                Row row = new Row(team.groupId(), team.name(), team.repo().toString(), pull.number(), pull.title(), pull.url(),
                        pull.createdAt().toString(), GitHubBriefBuilder.days(pull.createdAt(), now), reviewers, labelled, null);
                candidates.add(new Candidate(row, team.repo(), pull.headSha()));
            }
        }
        List<Row> listed = candidates.stream().sorted(Comparator.comparing(candidate -> candidate.row().createdAt()))
                .limit(MOST_ROWS)
                .map(candidate -> withChecks(candidate, priority))
                .toList();
        Instant asOf = times.stream().min(Comparator.naturalOrder()).orElse(now);
        return new Radar(properties.getReviewLabel(), properties.getRadarMinutes(), budget.backgroundAllowed(), asOf.toString(),
                stale, unread, listed);
    }

    // A row's checks: the run on its head, or null when GitHub can't say now (the row still shows).
    private Row withChecks(Candidate candidate, Priority priority) {
        Row row = candidate.row();
        GitHubBriefBuilder.CheckState checks = null;
        if (candidate.headSha() != null) {
            try {
                checks = GitHubBriefBuilder.checkState(reader.checkRuns(candidate.repo(), candidate.headSha(), priority).value());
            } catch (GitHubException refusal) {
                if (refusal.getLastCopy() instanceof GitHubData.Checks copy) {
                    checks = GitHubBriefBuilder.checkState(copy);
                }
            }
        }
        return new Row(row.groupId(), row.team(), row.repo(), row.number(), row.title(), row.url(), row.createdAt(), row.days(),
                row.reviewers(), row.labelled(), checks);
    }

    @SuppressWarnings("unchecked")
    private static Optional<List<GitHubData.Pull>> copyOf(GitHubException refusal) {
        boolean waitable = refusal.getCode() == GitHubException.Code.BUSY || refusal.getCode() == GitHubException.Code.UNREACHABLE;
        if (waitable && refusal.getLastCopy() instanceof List<?> copy) {
            return Optional.of((List<GitHubData.Pull>) copy);
        }
        return Optional.empty();
    }

    // The teams whose pull requests this person watches.
    private List<Groups> watched(Person viewer) {
        if (CallRoles.isStaff(viewer)) {
            Set<String> classes = courses.getGroupNames().stream().collect(Collectors.toSet());
            List<String> mine = groups.findGroupsByPersonId(viewer.getId()).stream()
                    .map(Groups::getName)
                    .filter(name -> name != null && classes.contains(name.trim().toUpperCase(Locale.ROOT)))
                    .map(name -> name.trim().toUpperCase(Locale.ROOT))
                    .distinct()
                    .toList();
            if (mine.isEmpty()) {
                return teams.all();
            }
            Map<Long, Groups> inCourses = new LinkedHashMap<>();
            mine.forEach(course -> teams.ofCourse(course).forEach(team -> inCourses.putIfAbsent(team.getId(), team)));
            return List.copyOf(inCourses.values());
        }
        if (CallRoles.isMentor(viewer)) {
            return teams.of(viewer).stream().filter(team -> !mentors.refusesGroup(viewer, team.getId())).toList();
        }
        throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MENTOR");
    }

    private List<Team> withRepos(List<Groups> watched) {
        return watched.stream()
                .sorted(Comparator.comparing(Groups::getName, String.CASE_INSENSITIVE_ORDER))
                .map(team -> repos.forGroup(team.getId()).map(repo -> new Team(team.getId(), team.getName(), repo)))
                .flatMap(Optional::stream)
                .limit(MOST_REPOS)
                .toList();
    }
}
