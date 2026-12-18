package com.open.spring.mvc.github.ship;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.lifecycle.CallJoined;
import com.open.spring.mvc.calls.lifecycle.CallLeft;
import com.open.spring.mvc.calls.lifecycle.CallStarted;
import com.open.spring.mvc.capstone.andon.CapstoneTeams;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubData;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubRepoRef;
import com.open.spring.mvc.github.GitHubTeamRepos;
import com.open.spring.mvc.groups.Groups;

import jakarta.annotation.PreDestroy;

/**
 * Ship moments (docs/github-showcase.md). While a capstone team's call has someone in it and the team saved a
 * public repo (GitHubTeamRepos), this looks at the repo every calls.github.watch-seconds at BACKGROUND priority:
 * the default branch's latest commits, the recently closed pull requests, and the head's checks (a re-run turns
 * them without a new commit). Every read goes through GitHubReader, so an unchanged answer is a 304 for its ETag. What is new since the call started becomes a moment: a merge, a push, or checks that flipped.
 *
 * A call shows at most one banner every 20 seconds: moments that arrive sooner wait and arrive as one ("2 pull
 * requests merged"). The room's state section "ship" (GitHubShipSection) carries the latest banner and the last
 * five moments; the TV feed (GitHubShipFeedSection) carries the banner to the team's own TV and SHIPPED to its
 * row on the classroom TV. All of it is in memory and goes when the call ends. The calls' lifecycle events start
 * and stop the watching, so Galène and the mesh behave the same. GitHub is asked on this class's own thread,
 * never on the calls supervisor's, and never without githubLive (the school's token, or
 * calls.github.background-without-token).
 */
@Service
public class GitHubShipWatcher {

    /** The longest pull request title a banner shows; a longer one ends with an ellipsis. */
    static final int TITLE_MAX = 72;
    static final int EVENTS_KEPT = 5;
    static final Duration BANNER_GAP = Duration.ofSeconds(20);
    private static final int COMMITS_READ = 30;
    private static final int PULLS_READ = 10;
    // A merge or squash commit is the merge's own moment, not a push: GitHub's default first lines for both.
    private static final Pattern MERGE_COMMIT = Pattern.compile("Merge pull request #\\d+\\b.*|.*\\(#\\d+\\)");
    private static final Logger logger = LoggerFactory.getLogger(GitHubShipWatcher.class);

    /** A merge the classroom TV shows on the team's row: when its banner appeared. */
    record Shipped(ShipEvent merge, Instant shownAt) {}

    private final ShowcaseGitHub github;
    private final GitHubTeamRepos repos;
    private final CapstoneTeams teams;
    private final CallDirectory directory;
    private final CallPresence presence;
    private final GitHubShowcaseProperties settings;
    private final Clock clock;
    private final boolean scheduling;
    private final Map<String, Watch> watches = new ConcurrentHashMap<>();
    private final Map<Long, Shipped> shipped = new ConcurrentHashMap<>();
    private ScheduledExecutorService executor;

    @Autowired
    public GitHubShipWatcher(ShowcaseGitHub github, GitHubTeamRepos repos, CapstoneTeams teams, CallDirectory directory,
            CallPresence presence, GitHubShowcaseProperties settings) {
        this(github, repos, teams, directory, presence, settings, Clock.systemUTC(), true);
    }

    /** For tests: nothing runs on its own, the test calls tick(). */
    GitHubShipWatcher(ShowcaseGitHub github, GitHubTeamRepos repos, CapstoneTeams teams, CallDirectory directory,
            CallPresence presence, GitHubShowcaseProperties settings, Clock clock) {
        this(github, repos, teams, directory, presence, settings, clock, false);
    }

    private GitHubShipWatcher(ShowcaseGitHub github, GitHubTeamRepos repos, CapstoneTeams teams, CallDirectory directory,
            CallPresence presence, GitHubShowcaseProperties settings, Clock clock, boolean scheduling) {
        this.github = github;
        this.repos = repos;
        this.teams = teams;
        this.directory = directory;
        this.presence = presence;
        this.settings = settings;
        this.clock = clock;
        this.scheduling = scheduling;
    }

    @EventListener
    public void started(CallStarted event) {
        consider(event.room());
    }

    @EventListener
    public void joined(CallJoined event) {
        consider(event.room());
    }

    /** The last person left: the call is still open for a moment, but nobody is there to see a ship moment. */
    @EventListener
    public void left(CallLeft event) {
        String room = event.room().getRoomName();
        if (presence.present(room).isEmpty()) {
            Watch watch = watches.get(room);
            if (watch != null) {
                watch.active = false;
            }
        }
    }

    @EventListener
    public void ended(CallEnded event) {
        watches.remove(event.room().getRoomName());
    }

    public boolean isWatching(String room) {
        Watch watch = watches.get(room);
        return watch != null && watch.active;
    }

    /** The room's "ship" state: {seq, holdSeconds, banner, events}, while its call is watched. */
    public Optional<Map<String, Object>> stateOf(String room) {
        Watch watch = watches.get(room);
        if (watch == null) {
            return Optional.empty();
        }
        synchronized (watch) {
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("seq", watch.seq);
            state.put("holdSeconds", settings.getShipHoldSeconds());
            state.put("banner", watch.banner == null ? null : watch.banner.view());
            state.put("events", watch.events.stream().map(ShipEvent::view).toList());
            return Optional.of(state);
        }
    }

    /**
     * What the team's own TV shows while the call is watched: the latest banner ({seq, holdSeconds, banner}), banner
     * null until the first moment. A TV plays only a seq it didn't see when it loaded, so it needs seq 0 before the
     * first moment to play that one.
     */
    public Optional<Map<String, Object>> bannerOf(String room) {
        Watch watch = watches.get(room);
        if (watch == null) {
            return Optional.empty();
        }
        synchronized (watch) {
            Map<String, Object> banner = new LinkedHashMap<>();
            banner.put("seq", watch.seq);
            banner.put("holdSeconds", settings.getShipHoldSeconds());
            banner.put("banner", watch.banner == null ? null : watch.banner.view());
            return Optional.of(banner);
        }
    }

    /** The teams (of these) whose merge showed within calls.github.ship-row-seconds, newest first. */
    public List<Map<String, Object>> shippedAmong(Collection<Groups> teamsOfRoom, Instant now) {
        Instant since = now.minusSeconds(settings.getShipRowSeconds());
        List<Map<String, Object>> rows = new ArrayList<>();
        teamsOfRoom.stream()
                .map(team -> Map.entry(team, Optional.ofNullable(shipped.get(team.getId()))))
                .filter(entry -> entry.getValue().filter(merge -> !merge.shownAt().isBefore(since)).isPresent())
                .sorted(Comparator.comparing((Map.Entry<Groups, Optional<Shipped>> entry) -> entry.getValue().get().shownAt()).reversed())
                .forEach(entry -> {
                    ShipEvent merge = entry.getValue().get().merge();
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("team", entry.getKey().getName());
                    row.put("number", merge.number());
                    row.put("title", merge.title());
                    row.put("at", entry.getValue().get().shownAt().toString());
                    rows.add(row);
                });
        return rows;
    }

    int rowSeconds() {
        return settings.getShipRowSeconds();
    }

    /** One look at every watched call's repo. Runs on this class's thread every watch-seconds. */
    public void tick() {
        if (!github.live()) {
            return;
        }
        for (Watch watch : List.copyOf(watches.values())) {
            if (watch.active) {
                look(watch);
            }
        }
        Instant old = clock.instant().minusSeconds(settings.getShipRowSeconds());
        shipped.values().removeIf(merge -> merge.shownAt().isBefore(old));
    }

    @PreDestroy
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private void consider(CallRoomEntity room) {
        if (room == null || room.getContextType() != CallContextType.GROUP || !github.live()) {
            return;
        }
        long groupId;
        try {
            groupId = Long.parseLong(room.getContextKey());
        } catch (NumberFormatException notAGroup) {
            return;
        }
        Optional<GitHubRepoRef> repo = repos.forGroup(groupId);
        if (repo.isEmpty()) {
            return;
        }
        // When the call started, as the room says; never later than now on this watcher's clock.
        Instant now = clock.instant();
        Instant startedAt = room.getStartedAt() != null && room.getStartedAt().isBefore(now) ? room.getStartedAt() : now;
        watches.compute(room.getRoomName(), (name, watch) -> {
            if (watch == null) {
                return new Watch(name, groupId, repo.get(), startedAt);
            }
            watch.active = true;
            return watch;
        });
        keepNewest();
        startTicking();
    }

    // At most watch-calls calls at once: the newest are kept, the oldest let go.
    private void keepNewest() {
        List<Watch> newestFirst = watches.values().stream()
                .sorted(Comparator.comparing((Watch watch) -> watch.startedAt).reversed()).toList();
        newestFirst.stream().skip(settings.getWatchCalls()).forEach(watch -> watches.remove(watch.room));
    }

    private synchronized void startTicking() {
        if (!scheduling || executor != null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "github-ship-watcher");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::tickSafely, 0, settings.getWatchSeconds(), TimeUnit.SECONDS);
    }

    private void tickSafely() {
        try {
            tick();
        } catch (RuntimeException e) {
            logger.warn("GitHub ship watcher: a look at the watched repos failed", e);
        }
    }

    private void look(Watch watch) {
        Instant now = clock.instant();
        try {
            if (watch.branch == null) {
                watch.branch = github.repo(watch.repo, Priority.BACKGROUND).value().defaultBranch();
            }
            List<GitHubData.Commit> commits = github.commits(watch.repo, watch.branch, null, COMMITS_READ, 1, Priority.BACKGROUND).value();
            List<GitHubData.Pull> closed = github.pulls(watch.repo, "closed", "updated", PULLS_READ, Priority.BACKGROUND).value();
            String head = commits.isEmpty() ? null : commits.get(0).sha();
            // The head's checks on every look, not only when the head moves: a re-run turns them on the same
            // commit. A background read sends its ETag, so an unchanged answer costs GitHub's limit nothing.
            GitHubData.Checks checks = head == null ? null : github.checks(watch.repo, head, Priority.BACKGROUND).value();
            synchronized (watch) {
                watch.pending.addAll(watch.compare(commits, closed, head, checks, now));
                publishIfDue(watch, now);
            }
        } catch (GitHubException refusal) {
            switch (refusal.getCode()) {
                case OFF -> watches.clear();
                case REPO_PRIVATE, NOT_FOUND, NO_REPO, LINK_NOT_ALLOWED -> watches.remove(watch.room);
                default -> logger.debug("GitHub ship watcher: {} skipped a look ({})", watch.repo, refusal.getCode());
            }
        }
    }

    private void publishIfDue(Watch watch, Instant now) {
        if (watch.pending.isEmpty() || (watch.lastBannerAt != null && Duration.between(watch.lastBannerAt, now).compareTo(BANNER_GAP) < 0)) {
            return;
        }
        ShipEvent banner = ShipEvent.bannerOf(watch.pending);
        watch.pending.forEach(watch.events::addFirst);
        while (watch.events.size() > EVENTS_KEPT) {
            watch.events.removeLast();
        }
        watch.pending.stream().filter(event -> ShipEvent.MERGE.equals(event.kind())).reduce((first, second) -> second)
                .ifPresent(merge -> shipped.put(watch.groupId, new Shipped(merge, now)));
        watch.pending.clear();
        watch.seq += 1;
        watch.banner = banner;
        watch.lastBannerAt = now;
        directory.publish(watch.room);
    }

    static String title(String title) {
        String clean = title == null ? "" : title.strip().replaceAll("\\s+", " ");
        return clean.length() <= TITLE_MAX ? clean : clean.substring(0, TITLE_MAX - 1).stripTrailing() + "…";
    }

    /** One watched call: what it has seen of the repo, and the moments it has shown. */
    private static final class Watch {
        final String room;
        final long groupId;
        final GitHubRepoRef repo;
        final Instant startedAt;
        volatile boolean active = true;
        String branch;
        Set<String> seenCommits;
        final Set<Integer> seenMerges = new HashSet<>();
        String head;
        String settledChecks;
        final List<ShipEvent> pending = new ArrayList<>();
        final Deque<ShipEvent> events = new ArrayDeque<>();
        int seq;
        ShipEvent banner;
        Instant lastBannerAt;

        Watch(String room, long groupId, GitHubRepoRef repo, Instant startedAt) {
            this.room = room;
            this.groupId = groupId;
            this.repo = repo;
            this.startedAt = startedAt;
        }

        // What is new since the last look. The first look sets what was there before the call, except what
        // happened after the call started (a merge, or a commit dated after it).
        List<ShipEvent> compare(List<GitHubData.Commit> commits, List<GitHubData.Pull> closed, String newHead,
                GitHubData.Checks checks, Instant now) {
            List<ShipEvent> found = new ArrayList<>();
            closed.stream()
                    .filter(pull -> pull.merged() && pull.mergedAt() != null && !pull.mergedAt().isBefore(startedAt))
                    .sorted(Comparator.comparing(GitHubData.Pull::mergedAt))
                    .filter(pull -> seenMerges.add(pull.number()))
                    .forEach(pull -> found.add(ShipEvent.merge(pull.number(), title(pull.title()), pull.url(), pull.mergedAt())));

            boolean first = seenCommits == null;
            if (first) {
                seenCommits = new HashSet<>();
            }
            int pushed = 0;
            GitHubData.Commit newest = null;
            for (GitHubData.Commit commit : commits) {
                boolean unseen = seenCommits.add(commit.sha());
                boolean counts = unseen && (!first || (commit.committedAt() != null && !commit.committedAt().isBefore(startedAt)));
                if (counts && !isMerge(commit)) {
                    pushed += 1;
                    if (newest == null) {
                        newest = commit;
                    }
                }
            }
            if (pushed > 0) {
                found.add(ShipEvent.push(pushed, branch, newest.url(), now));
            }

            if (checks != null) {
                String state = checks.state();
                if ("passing".equals(state) || "failing".equals(state)) {
                    if (settledChecks != null && !settledChecks.equals(state)) {
                        found.add(ShipEvent.checks(state, branch, now));
                    }
                    settledChecks = state;
                }
            }
            if (newHead != null) {
                head = newHead;
            }
            return found;
        }

        private static boolean isMerge(GitHubData.Commit commit) {
            String message = commit.message() == null ? "" : commit.message();
            String firstLine = message.lines().findFirst().orElse("").strip();
            return MERGE_COMMIT.matcher(firstLine).matches();
        }
    }
}
