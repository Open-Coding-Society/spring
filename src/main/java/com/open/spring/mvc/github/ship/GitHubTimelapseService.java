package com.open.spring.mvc.github.ship;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.capstone.andon.CapstoneTeams;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubData;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubRepoRef;
import com.open.spring.mvc.github.GitHubTeamRepos;
import com.open.spring.mvc.groups.Groups;

import jakarta.annotation.PreDestroy;

/**
 * Built in public: a team's commits each week since capstone.timelapse.since and its totals (commits, and pull
 * requests merged), read through GitHubReader at most calls.github.timelapse-pages pages of 100 commits and kept
 * for calls.github.timelapse-hours. A person waiting (the team room) reads at ASKED priority; the classroom TV's
 * slide never waits: its feed (GitHubTimelapseFeedSection) shows only what is kept, and this class refreshes the
 * teams of a class whose TV asked, on its own thread at BACKGROUND priority, only while githubLive allows reads
 * nobody asked for. Without it a team keeps its last copy, or is left off the slide.
 */
@Service
public class GitHubTimelapseService {

    static final int PER_PAGE = 100;
    // A class TV that asked within this long is still showing the slide, so its teams are kept fresh.
    private static final Duration WANTED_FOR = Duration.ofMinutes(10);
    private static final int REFRESH_SECONDS = 60;
    private static final int SLIDE_TEAMS = 12;
    private static final Logger logger = LoggerFactory.getLogger(GitHubTimelapseService.class);

    /** A team's timelapse and when it was read. */
    private record Kept(Map<String, Object> view, Instant asOf) {}

    private final ShowcaseGitHub github;
    private final GitHubTeamRepos repos;
    private final CapstoneTeams teams;
    private final GitHubTimelapseScreens screens;
    private final GitHubShowcaseProperties settings;
    private final CapstoneTimelapseProperties timelapse;
    private final CallsProperties calls;
    private final Clock clock;
    private final boolean scheduling;
    private final Map<Long, Kept> kept = new ConcurrentHashMap<>();
    private final Map<String, Instant> wanted = new ConcurrentHashMap<>();
    private ScheduledExecutorService executor;

    @Autowired
    public GitHubTimelapseService(ShowcaseGitHub github, GitHubTeamRepos repos, CapstoneTeams teams,
            GitHubTimelapseScreens screens, GitHubShowcaseProperties settings, CapstoneTimelapseProperties timelapse,
            CallsProperties calls) {
        this(github, repos, teams, screens, settings, timelapse, calls, Clock.systemUTC(), true);
    }

    /** For tests: nothing runs on its own, the test calls refresh(). */
    GitHubTimelapseService(ShowcaseGitHub github, GitHubTeamRepos repos, CapstoneTeams teams, GitHubTimelapseScreens screens,
            GitHubShowcaseProperties settings, CapstoneTimelapseProperties timelapse, CallsProperties calls, Clock clock) {
        this(github, repos, teams, screens, settings, timelapse, calls, clock, false);
    }

    private GitHubTimelapseService(ShowcaseGitHub github, GitHubTeamRepos repos, CapstoneTeams teams,
            GitHubTimelapseScreens screens, GitHubShowcaseProperties settings, CapstoneTimelapseProperties timelapse,
            CallsProperties calls, Clock clock, boolean scheduling) {
        this.github = github;
        this.repos = repos;
        this.teams = teams;
        this.screens = screens;
        this.settings = settings;
        this.timelapse = timelapse;
        this.calls = calls;
        this.clock = clock;
        this.scheduling = scheduling;
    }

    /** A class name as its class group is named, or empty when no such class is set up. */
    public Optional<String> course(String course) {
        return teams.course(course);
    }

    /**
     * A team's timelapse: {groupId, team, since, weeks: [{start, commits}], commits, merged, partial, asOf}. The
     * kept copy while it is fresh; otherwise GitHub is asked, and a busy or unreachable GitHub answers with the
     * kept copy. Refusals: GITHUB_OFF, GITHUB_NO_REPO and the reader's own.
     */
    public Map<String, Object> forGroup(long groupId, Priority priority) {
        if (!github.on()) {
            throw new GitHubException(GitHubException.Code.OFF);
        }
        GitHubRepoRef ref = repos.forGroup(groupId).orElseThrow(() -> new GitHubException(GitHubException.Code.NO_REPO));
        Kept copy = kept.get(groupId);
        if (copy != null && isFresh(copy)) {
            return copy.view();
        }
        try {
            Map<String, Object> view = read(groupId, ref, priority);
            kept.put(groupId, new Kept(view, clock.instant()));
            return view;
        } catch (GitHubException refusal) {
            if (copy == null) {
                throw refusal;
            }
            Map<String, Object> stale = new LinkedHashMap<>(copy.view());
            stale.put("stale", true);
            throw refusal.withLastCopy(stale, copy.asOf());
        }
    }

    /**
     * The classroom TV's slide for a class whose teacher turned it on: {from, teams: [{team, weeks, commits,
     * merged, since}]} from what is kept, never asking GitHub (a TV poll can't wait). Asking marks the class as
     * wanted, so its teams are refreshed in the background.
     */
    public Optional<Map<String, Object>> slide(String course) {
        if (!screens.isOn(course)) {
            return Optional.empty();
        }
        Optional<String> name = teams.course(course);
        if (name.isEmpty()) {
            return Optional.empty();
        }
        wanted.put(name.get(), clock.instant());
        startRefreshing();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Groups team : teams.ofCourse(name.get())) {
            Kept copy = kept.get(team.getId());
            if (copy == null || rows.size() >= SLIDE_TEAMS) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("team", team.getName());
            row.put("since", copy.view().get("since"));
            row.put("from", copy.view().get("from"));
            row.put("weeks", counts(copy.view()));
            row.put("commits", copy.view().get("commits"));
            row.put("merged", copy.view().get("merged"));
            rows.add(row);
        }
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> slide = new LinkedHashMap<>();
        slide.put("teams", rows);
        return Optional.of(slide);
    }

    /** Reads again, at BACKGROUND priority, the teams of every class whose TV showed the slide lately. */
    public void refresh() {
        if (!github.live()) {
            return;
        }
        Instant since = clock.instant().minus(WANTED_FOR);
        wanted.values().removeIf(at -> at.isBefore(since));
        for (String course : List.copyOf(wanted.keySet())) {
            if (!screens.isOn(course)) {
                continue;
            }
            for (Groups team : teams.ofCourse(course)) {
                Optional<GitHubRepoRef> ref = repos.forGroup(team.getId());
                Kept copy = kept.get(team.getId());
                if (ref.isEmpty() || (copy != null && isFresh(copy))) {
                    continue;
                }
                try {
                    kept.put(team.getId(), new Kept(read(team.getId(), ref.get(), Priority.BACKGROUND), clock.instant()));
                } catch (GitHubException refusal) {
                    logger.debug("GitHub timelapse: {} kept its last copy ({})", ref.get(), refusal.getCode());
                }
            }
        }
    }

    @PreDestroy
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    // The slide's bars: each week's count, oldest first.
    private static List<Object> counts(Map<String, Object> view) {
        return view.get("weeks") instanceof List<?> weeks
                ? weeks.stream().map(week -> ((Map<?, ?>) week).get("commits")).map(Object.class::cast).toList()
                : List.of();
    }

    private boolean isFresh(Kept copy) {
        return copy.asOf().plus(Duration.ofHours(settings.getTimelapseHours())).isAfter(clock.instant());
    }

    private synchronized void startRefreshing() {
        if (!scheduling || executor != null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "github-timelapse");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(() -> {
            try {
                refresh();
            } catch (RuntimeException e) {
                logger.warn("GitHub timelapse: a background refresh failed", e);
            }
        }, 0, REFRESH_SECONDS, TimeUnit.SECONDS);
    }

    private Map<String, Object> read(long groupId, GitHubRepoRef ref, Priority priority) {
        ZoneId zone = calls.schoolZone();
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, zone);
        LocalDate since = timelapse.start(today);
        Instant sinceAt = since.atStartOfDay(zone).toInstant();
        List<Instant> times = new ArrayList<>();
        boolean partial = false;
        int pages = github.readsPages() ? settings.getTimelapsePages() : 1;
        for (int page = 1; page <= pages; page++) {
            List<GitHubData.Commit> commits = github.commits(ref, null, sinceAt, PER_PAGE, page, priority).value();
            commits.stream().map(GitHubData.Commit::committedAt).filter(Objects::nonNull).forEach(times::add);
            if (commits.size() < PER_PAGE) {
                break;
            }
            partial = page == pages;
        }
        int merged = (int) github.pulls(ref, "closed", "updated", PER_PAGE, priority).value().stream()
                .filter(pull -> pull.merged() && pull.mergedAt() != null && !pull.mergedAt().isBefore(sinceAt)).count();
        List<GitHubTimelapseWeeks.Week> weeks = GitHubTimelapseWeeks.count(since, today, times, zone);

        Map<String, Object> view = new LinkedHashMap<>();
        view.put("groupId", groupId);
        view.put("team", teams.team(groupId).map(Groups::getName).orElse(null));
        view.put("since", since.toString());
        view.put("from", weeks.isEmpty() ? since.toString() : weeks.get(0).start().toString());
        view.put("weeks", weeks.stream().map(week -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("start", week.start().toString());
            entry.put("commits", week.commits());
            return entry;
        }).toList());
        view.put("commits", times.size());
        view.put("merged", merged);
        view.put("partial", partial);
        view.put("asOf", now.toString());
        view.put("stale", false);
        return view;
    }
}
