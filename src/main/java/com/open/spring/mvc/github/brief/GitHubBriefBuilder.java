package com.open.spring.mvc.github.brief;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.github.GitHubAnswer;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubData;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubRepoRef;

/**
 * A team's brief: what it did on GitHub since a time (docs/github-loop.md). Four reads through the kit's reader and
 * cache, after the repo answer the reader keeps anyway: the commits since, the pull requests by update, the issues
 * updated since (with their bodies, for the action markers) and the check runs on the default branch. The issues are
 * read from ACTION_LOOKBACK before since, so an issue opened from the minutes while the call still ran is still its
 * line's; the brief's actionsSince says from when, and only the issues' counts keep to since. When GitHub is busy or
 * unreachable, the brief is made from the copies the reader kept, and the refusal carries it as the last copy, so a
 * page shows what it last knew with when.
 */
@Component
public class GitHubBriefBuilder {

    static final int RECENT = 8;
    static final int RECENT_PER_AUTHOR = 3;
    static final int MESSAGE_LENGTH = 120;
    static final int DEFAULT_DAYS = 7;
    private static final int MOST_COMMITS = 100;
    private static final int MOST_PULLS = 50;
    private static final int MOST_ISSUES = 100;
    /** Longer than a mentor call runs: the minutes are posted before the call ends, and its issues may open then. */
    static final Duration ACTION_LOOKBACK = Duration.ofHours(3);

    /**
     * The brief as GET /api/github/brief/{groupId} answers it. actionsSince is when the read for action markers
     * starts: a Next steps line posted after it that no action names is not on GitHub yet.
     */
    public record Brief(String repo, String since, String actionsSince, String asOf, boolean stale, Commits commits,
            Pulls pulls, IssueCounts issues, CheckState checks, List<Action> actions) {
        Brief asStale() {
            return new Brief(repo, since, actionsSince, asOf, true, commits, pulls, issues, checks, actions);
        }
    }

    public record Commits(int count, List<Author> authors, List<Recent> recent) {
    }

    /** One login with its commits since, and the first lines of its newest few (Who's been on what). */
    public record Author(String login, int count, List<String> recent) {
    }

    public record Recent(String sha7, String message, String login, String url) {
    }

    public record Pulls(List<Merged> merged, List<Opened> opened, List<Waiting> waiting) {
    }

    public record Merged(int number, String title, String url, String mergedAt) {
    }

    public record Opened(int number, String title, String url, String createdAt) {
    }

    /** An open pull request older than calls.github.review-days. checks is null: the brief reads no checks per PR. */
    public record Waiting(int number, String title, String url, int days, CheckState checks) {
    }

    public record IssueCounts(int closed, int opened) {
    }

    public record CheckState(String state, List<String> failing) {
    }

    public record Action(String key, ActionIssue issue) {
    }

    public record ActionIssue(int number, String title, String state, String url) {
    }

    private final GitHubReader reader;
    private final GitHubBriefProperties properties;
    private final Clock clock;

    @Autowired
    public GitHubBriefBuilder(GitHubReader reader, GitHubBriefProperties properties) {
        this(reader, properties, Clock.systemUTC());
    }

    public GitHubBriefBuilder(GitHubReader reader, GitHubBriefProperties properties, Clock clock) {
        this.reader = reader;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * The time a brief starts from: the one asked for, else the end of the team's last call, else a week ago; never
     * further back than calls.github.brief-max-days nor later than now. A time is cut to its minute and a week or the
     * limit to the hour, so the reads it names stay the same between requests and the kit's cache answers them.
     */
    public Instant since(Instant asked, Optional<Instant> lastCallEnd) {
        Instant now = clock.instant();
        Instant earliest = now.minus(Duration.ofDays(properties.getBriefMaxDays())).truncatedTo(ChronoUnit.HOURS);
        Instant chosen = asked != null ? asked.truncatedTo(ChronoUnit.MINUTES)
                : lastCallEnd.map(end -> end.truncatedTo(ChronoUnit.MINUTES))
                        .orElse(now.minus(Duration.ofDays(DEFAULT_DAYS)).truncatedTo(ChronoUnit.HOURS));
        if (chosen.isBefore(earliest)) {
            return earliest;
        }
        return chosen.isAfter(now) ? now.truncatedTo(ChronoUnit.MINUTES) : chosen;
    }

    /** The brief, or a GitHubException (BUSY and UNREACHABLE carry the brief made from the kept copies). */
    public Brief build(long groupId, GitHubRepoRef ref, Instant since, Priority priority) {
        List<GitHubException> refusals = new ArrayList<>();
        List<Instant> times = new ArrayList<>();
        GitHubData.Repo repo = read(() -> reader.repo(ref, priority), GitHubData.Repo.class, refusals, times);
        List<GitHubData.Commit> commits = list(read(() -> reader.commits(ref, null, since, MOST_COMMITS, priority), List.class,
                refusals, times));
        List<GitHubData.Pull> pulls = list(read(() -> reader.pulls(ref, "all", "updated", MOST_PULLS, priority), List.class,
                refusals, times));
        List<GitHubData.Issue> issues = list(read(() -> reader.issues(ref, actionsSince(since), "all", MOST_ISSUES, priority),
                List.class, refusals, times));
        String branch = repo.defaultBranch() == null ? "main" : repo.defaultBranch();
        GitHubData.Checks checks = read(() -> reader.checkRuns(ref, branch, priority), GitHubData.Checks.class, refusals, times);
        Instant asOf = times.stream().min(Comparator.naturalOrder()).orElse(clock.instant());
        String name = repo.fullName() != null && GitHubRepoRef.isRepo(repo.fullName()) ? repo.fullName() : ref.toString();
        Brief brief = compose(groupId, name, since, clock.instant(), asOf, properties.getReviewDays(), commits, pulls, issues, checks);
        if (!refusals.isEmpty()) {
            GitHubException first = refusals.get(0);
            throw new GitHubException(first.getCode(), first.getRetryAfterSeconds()).withLastCopy(brief.asStale(), asOf);
        }
        return brief;
    }

    // One read: its answer, or the copy a busy or unreachable GitHub left (the refusal is kept to answer with).
    // Without a copy of the right kind the refusal goes up as it is, carrying no other read's copy.
    private static <T> T read(Supplier<GitHubAnswer<?>> read, Class<T> kind, List<GitHubException> refusals, List<Instant> times) {
        try {
            GitHubAnswer<?> answer = read.get();
            times.add(answer.asOf());
            return kind.cast(answer.value());
        } catch (GitHubException refusal) {
            boolean waitable = refusal.getCode() == GitHubException.Code.BUSY || refusal.getCode() == GitHubException.Code.UNREACHABLE;
            if (waitable && kind.isInstance(refusal.getLastCopy())) {
                refusals.add(refusal);
                if (refusal.getAsOf() != null) {
                    times.add(refusal.getAsOf());
                }
                return kind.cast(refusal.getLastCopy());
            }
            throw waitable ? new GitHubException(refusal.getCode(), refusal.getRetryAfterSeconds()) : refusal;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> list(List<?> value) {
        return value == null ? List.of() : (List<T>) value;
    }

    /** The brief from what GitHub answered, as of now. */
    static Brief compose(long groupId, String repo, Instant since, Instant now, Instant asOf, int reviewDays,
            List<GitHubData.Commit> commits, List<GitHubData.Pull> pulls, List<GitHubData.Issue> issues, GitHubData.Checks checks) {
        return new Brief(repo, since.toString(), actionsSince(since).toString(), asOf.toString(), false, commits(commits),
                pulls(pulls, since, now, reviewDays), issueCounts(issues, since), checkState(checks), actions(issues, groupId));
    }

    /** Where the read for action markers starts: ACTION_LOOKBACK before since. */
    static Instant actionsSince(Instant since) {
        return since.minus(ACTION_LOOKBACK);
    }

    private static Commits commits(List<GitHubData.Commit> commits) {
        Map<String, List<GitHubData.Commit>> byLogin = new LinkedHashMap<>();
        for (GitHubData.Commit commit : commits) {
            if (commit.author() != null) {
                byLogin.computeIfAbsent(commit.author(), login -> new ArrayList<>()).add(commit);
            }
        }
        List<Author> authors = byLogin.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, List<GitHubData.Commit>> entry) -> entry.getValue().size()).reversed())
                .map(entry -> new Author(entry.getKey(), entry.getValue().size(),
                        entry.getValue().stream().limit(RECENT_PER_AUTHOR).map(commit -> firstLine(commit.message())).toList()))
                .toList();
        List<Recent> recent = commits.stream().limit(RECENT)
                .map(commit -> new Recent(sha7(commit.sha()), firstLine(commit.message()), commit.author(), commit.url()))
                .toList();
        return new Commits(commits.size(), authors, recent);
    }

    private static Pulls pulls(List<GitHubData.Pull> pulls, Instant since, Instant now, int reviewDays) {
        List<Merged> merged = pulls.stream()
                .filter(pull -> pull.mergedAt() != null && !pull.mergedAt().isBefore(since))
                .map(pull -> new Merged(pull.number(), pull.title(), pull.url(), pull.mergedAt().toString()))
                .toList();
        List<Opened> opened = pulls.stream()
                .filter(pull -> "open".equals(pull.state()) && pull.createdAt() != null && !pull.createdAt().isBefore(since))
                .map(pull -> new Opened(pull.number(), pull.title(), pull.url(), pull.createdAt().toString()))
                .toList();
        List<Waiting> waiting = pulls.stream()
                .filter(pull -> "open".equals(pull.state()) && !pull.draft() && pull.createdAt() != null
                        && days(pull.createdAt(), now) >= reviewDays)
                .sorted(Comparator.comparing(GitHubData.Pull::createdAt))
                .map(pull -> new Waiting(pull.number(), pull.title(), pull.url(), days(pull.createdAt(), now), null))
                .toList();
        return new Pulls(merged, opened, waiting);
    }

    private static IssueCounts issueCounts(List<GitHubData.Issue> issues, Instant since) {
        int closed = (int) issues.stream().filter(issue -> issue.closedAt() != null && !issue.closedAt().isBefore(since)).count();
        int opened = (int) issues.stream().filter(issue -> issue.createdAt() != null && !issue.createdAt().isBefore(since)).count();
        return new IssueCounts(closed, opened);
    }

    /** passing, failing (with the names that failed), pending while any runs, or none without runs. */
    static CheckState checkState(GitHubData.Checks checks) {
        if (checks == null) {
            return new CheckState("none", List.of());
        }
        return new CheckState(checks.state(), checks.failing());
    }

    private static List<Action> actions(List<GitHubData.Issue> issues, long groupId) {
        return ActionMarkers.scan(issues, groupId).entrySet().stream()
                .map(entry -> new Action(entry.getKey(), new ActionIssue(entry.getValue().number(), entry.getValue().title(),
                        entry.getValue().state(), entry.getValue().url())))
                .toList();
    }

    static int days(Instant from, Instant now) {
        return (int) Math.max(0, Duration.between(from, now).toDays());
    }

    private static String sha7(String sha) {
        return sha == null ? "" : sha.substring(0, Math.min(7, sha.length()));
    }

    /** A message's first line, cut to MESSAGE_LENGTH characters with an ellipsis when longer. */
    static String firstLine(String message) {
        if (message == null) {
            return "";
        }
        String line = message.strip().lines().findFirst().orElse("").strip();
        if (line.codePointCount(0, line.length()) <= MESSAGE_LENGTH) {
            return line;
        }
        return line.substring(0, line.offsetByCodePoints(0, MESSAGE_LENGTH - 1)) + "…";
    }
}
