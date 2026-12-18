package com.open.spring.mvc.github;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.open.spring.mvc.calls.ManualCallScheduler;
import com.open.spring.mvc.github.GitHubBudget.Priority;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** GitHubReader against a stand-in GitHub on this machine: what it asks, how, and what it does with each answer. */
class GitHubReaderTest {

    private static final String TOKEN = "ghp_fixtureToken0123456789abcdefghijklmnop";
    private static final GitHubRepoRef TEAM = new GitHubRepoRef("ocs-demo", "comm-and-cap");
    private static final String REPO = "/repos/ocs-demo/comm-and-cap";
    private static final String SHA = "4f1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e6f7a8b9c";

    private final ManualCallScheduler.TestClock clock = new ManualCallScheduler().clock;
    private final GitHubProperties properties = new GitHubProperties();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private GitHubStub stub;

    @BeforeEach
    void start() {
        stub = new GitHubStub();
        logs.start();
        Logger logger = (Logger) LoggerFactory.getLogger("com.open.spring.mvc.github");
        logger.setLevel(Level.TRACE);
        logger.addAppender(logs);
    }

    @AfterEach
    void stop() {
        stub.close();
        Logger logger = (Logger) LoggerFactory.getLogger("com.open.spring.mvc.github");
        logger.detachAppender(logs);
        logger.setLevel(null);
    }

    private GitHubReader reader(String token) {
        GitHubApi api = new GitHubApi(stub.baseUrl(), token);
        return new GitHubReader(properties, api, new GitHubBudget(properties, api.hasToken(), clock),
                new GitHubCache(properties, clock), clock);
    }

    private static GitHubException refused(GitHubException.Code code, Supplier<?> read) {
        GitHubException refusal = assertThrows(GitHubException.class, read::get);
        assertEquals(code, refusal.getCode());
        return refusal;
    }

    @Test
    void everyReadIsAGetToTheApiWithGitHubsHeadersAndNoTokenWhenNoneIsSet() {
        stub.answer(REPO, 200, "repo.json");

        GitHubData.Repo repo = reader("").repo(TEAM, Priority.ASKED).value();

        assertEquals("ocs-demo/comm-and-cap", repo.fullName());
        assertFalse(repo.isPrivate());
        assertEquals("main", repo.defaultBranch());
        assertEquals("Team site and planner for OCS Comm and Cap", repo.description());
        assertEquals("https://ocs-demo.github.io/comm-and-cap/", repo.homepage());
        assertTrue(repo.hasPages());
        assertEquals(Instant.parse("2026-12-16T21:39:58Z"), repo.pushedAt());
        GitHubStub.Asked asked = stub.asked.get(0);
        assertEquals("GET", asked.method());
        assertEquals("application/vnd.github+json", asked.header("Accept"));
        assertEquals("2022-11-28", asked.header("X-GitHub-Api-Version"));
        assertEquals("OCS-Calls", asked.header("User-Agent"));
        assertNull(asked.header("Authorization"));
    }

    @Test
    void theTokenGoesOnlyInTheAuthorizationHeaderAndNeverIntoAnErrorOrALogLine() {
        stub.answer(REPO, 200, "repo.json");
        stub.answer(REPO + "/languages", 401, null);
        GitHubReader reader = reader(TOKEN);

        reader.repo(TEAM, Priority.ASKED);
        assertEquals("Bearer " + TOKEN, stub.asked.get(0).header("Authorization"));
        GitHubException badToken = refused(GitHubException.Code.UNREACHABLE, () -> reader.languages(TEAM, Priority.ASKED));
        stub.close();
        clock.advance(Duration.ofMinutes(11));
        GitHubException down = refused(GitHubException.Code.UNREACHABLE, () -> reader.repo(TEAM, Priority.ASKED));

        for (GitHubException refusal : List.of(badToken, down)) {
            assertFalse(String.valueOf(refusal.getMessage()).contains(TOKEN));
            assertFalse(String.valueOf(refusal.getCause()).contains(TOKEN));
        }
        assertFalse(logs.list.isEmpty(), "a refused token is logged, without the token");
        for (ILoggingEvent event : logs.list) {
            assertFalse(event.getFormattedMessage().contains(TOKEN), event.getFormattedMessage());
            assertFalse(event.getThrowableProxy() != null && event.getThrowableProxy().getMessage() != null
                    && event.getThrowableProxy().getMessage().contains(TOKEN));
        }
        assertFalse(new GitHubApi(stub.baseUrl(), TOKEN).toString().contains(TOKEN));
    }

    @Test
    void aRedirectIsNeverFollowed() {
        stub.answer(REPO, 301, null, "Location", stub.baseUrl() + "/repos/ocs-demo/renamed");
        stub.answer("/repos/ocs-demo/renamed", 200, "repo.json");

        refused(GitHubException.Code.NOT_FOUND, () -> reader("").repo(TEAM, Priority.ASKED));
        assertEquals(0, stub.count("/repos/ocs-demo/renamed"));
    }

    @Test
    void aPrivateRepoIsRefusedEvenWhenTheTokenCouldReadIt() {
        stub.answer("/repos/ocs-demo/secret", 200, "repo-private.json");
        stub.answer("/repos/ocs-demo/secret/commits?per_page=30", 200, "commits.json");
        GitHubRepoRef secret = new GitHubRepoRef("ocs-demo", "secret");
        GitHubReader reader = reader(TOKEN);

        refused(GitHubException.Code.REPO_PRIVATE, () -> reader.repo(secret, Priority.ASKED));
        refused(GitHubException.Code.REPO_PRIVATE, () -> reader.commits(secret, null, null, 30, Priority.ASKED));
        assertEquals(0, stub.count("/repos/ocs-demo/secret/commits?per_page=30"), "nothing in it is read");
        assertEquals(1, stub.count("/repos/ocs-demo/secret"), "whether it is private is kept like any answer");
    }

    @Test
    void withoutATokenGitHubAnswersAPrivateRepoAsNotFoundAndNothingElseIsAsked() {
        stub.answer(REPO + "/commits?per_page=30", 200, "commits.json");
        GitHubReader reader = reader("");

        refused(GitHubException.Code.NOT_FOUND, () -> reader.repo(new GitHubRepoRef("ocs-demo", "secret"), Priority.ASKED));
        assertEquals(3, reader.commits(TEAM, null, null, 30, Priority.ASKED).value().size());
        assertEquals(0, stub.count(REPO), "an answer without a token is always a public repo's");
    }

    @Test
    void anAddressIsBuiltOnlyFromCheckedPartsAndNamesAreEncodedOneAtATime() {
        GitHubReader reader = reader("");
        for (String path : List.of("../secrets.txt", "%2e%2e/secrets.txt", "src/Login\n.java", "src//Login.java", "/etc/passwd",
                "src/", "src\\Login.java")) {
            refused(GitHubException.Code.LINK_NOT_ALLOWED, () -> reader.file(TEAM, "main", path, Priority.ASKED));
        }
        for (String ref : List.of("a/../b", "..", "main\n", "ma in", "%2e%2e")) {
            refused(GitHubException.Code.LINK_NOT_ALLOWED, () -> reader.file(TEAM, ref, "src/Login.java", Priority.ASKED));
            refused(GitHubException.Code.LINK_NOT_ALLOWED, () -> reader.commit(TEAM, ref, Priority.ASKED));
        }
        refused(GitHubException.Code.LINK_NOT_ALLOWED, () -> reader.pull(TEAM, 0, Priority.ASKED));
        refused(GitHubException.Code.LINK_NOT_ALLOWED, () -> reader.pulls(TEAM, "all;drop", "updated", 30, Priority.ASKED));
        assertTrue(stub.asked.isEmpty(), "nothing went to GitHub");

        stub.answer(REPO + "/contents/docs/Meeting%20Notes.md?ref=feature%2Fnotes", 200, "contents-file.json");
        reader.file(TEAM, "feature/notes", "docs/Meeting Notes.md", Priority.ASKED);
        assertEquals(1, stub.count(REPO + "/contents/docs/Meeting%20Notes.md?ref=feature%2Fnotes"));
    }

    @Test
    void anETagAnswerOf304RefreshesTheCopyWithoutReadingItAgain() {
        stub.answer(REPO, request -> request.header("If-None-Match") == null
                ? new GitHubStub.Answer(200, GitHubStub.pairs("ETag", "W/\"abc\""), GitHubStub.fixture("repo.json"), false)
                : new GitHubStub.Answer(304, GitHubStub.pairs("ETag", "W/\"abc\""), null, false));
        GitHubReader reader = reader("");

        Instant first = reader.repo(TEAM, Priority.ASKED).asOf();
        reader.repo(TEAM, Priority.ASKED);
        assertEquals(1, stub.count(REPO), "within cache-minutes the copy is used");

        clock.advance(Duration.ofMinutes(11));
        GitHubAnswer<GitHubData.Repo> again = reader.repo(TEAM, Priority.ASKED);

        assertEquals(2, stub.count(REPO));
        assertEquals("W/\"abc\"", stub.asked.get(1).header("If-None-Match"));
        assertEquals("ocs-demo/comm-and-cap", again.value().fullName());
        assertTrue(again.asOf().isAfter(first), "GitHub confirmed the copy just now");
    }

    @Test
    void aBackgroundReadAsksAgainEachTimeWithItsETagSoAWatcherSeesAChangeAtOnce() {
        stub.answer(REPO, request -> request.header("If-None-Match") == null
                ? new GitHubStub.Answer(200, GitHubStub.pairs("ETag", "W/\"abc\""), GitHubStub.fixture("repo.json"), false)
                : new GitHubStub.Answer(304, GitHubStub.pairs("ETag", "W/\"abc\""), null, false));
        stub.answer(REPO + "/commits/" + SHA, 200, "commit.json");
        GitHubReader reader = reader(TOKEN);

        reader.repo(TEAM, Priority.BACKGROUND);
        GitHubAnswer<GitHubData.Repo> again = reader.repo(TEAM, Priority.BACKGROUND);
        assertEquals(2, stub.count(REPO), "a watcher's second look asks GitHub, within cache-minutes too");
        assertEquals("W/\"abc\"", stub.asked.get(1).header("If-None-Match"), "with the ETag, so nothing new is a 304");
        assertEquals("ocs-demo/comm-and-cap", again.value().fullName());
        reader.repo(TEAM, Priority.ASKED);
        assertEquals(2, stub.count(REPO), "a person waiting still gets the kept copy");

        reader.commit(TEAM, SHA, Priority.BACKGROUND);
        reader.commit(TEAM, SHA, Priority.BACKGROUND);
        assertEquals(1, stub.count(REPO + "/commits/" + SHA), "what can't change is never asked for again");
    }

    @Test
    void commitsReadALaterPageWithGitHubsPageParameter() {
        stub.answer(REPO + "/commits?per_page=100&sha=main", 200, "commits.json");
        stub.answer(REPO + "/commits?per_page=100&page=2&sha=main", 200, "commits.json");
        GitHubReader reader = reader("");

        reader.commits(TEAM, "main", null, 100, 1, Priority.ASKED);
        reader.commits(TEAM, "main", null, 100, 2, Priority.ASKED);
        reader.commits(TEAM, "main", null, 100, 0, Priority.ASKED);

        assertEquals(1, stub.count(REPO + "/commits?per_page=100&sha=main"),
                "page 1, or less, is the same address with no page parameter, so the second read is its copy");
        assertEquals(1, stub.count(REPO + "/commits?per_page=100&page=2&sha=main"));
    }

    @Test
    void anAnswerSaysWhetherItIsTheCopyKeptFromAnEarlierRead() {
        stub.answer(REPO, request -> request.header("If-None-Match") == null
                ? new GitHubStub.Answer(200, GitHubStub.pairs("ETag", "W/\"abc\""), GitHubStub.fixture("repo.json"), false)
                : new GitHubStub.Answer(304, GitHubStub.pairs("ETag", "W/\"abc\""), null, false));
        GitHubReader reader = reader("");

        assertFalse(reader.repo(TEAM, Priority.ASKED).cached(), "read from GitHub");
        assertTrue(reader.repo(TEAM, Priority.ASKED).cached(), "within cache-minutes, nothing was asked");
        clock.advance(Duration.ofMinutes(11));
        assertFalse(reader.repo(TEAM, Priority.ASKED).cached(), "GitHub was asked, and confirmed the copy with a 304");
        assertEquals(2, stub.count(REPO));
    }

    @Test
    void aCommitOrFileAtAWholeShaIsKeptForImmutableHoursAndABranchOnlyForCacheMinutes() {
        stub.answer(REPO + "/commits/" + SHA, 200, "commit.json");
        stub.answer(REPO + "/commits/main", 200, "commit.json");
        stub.answer(REPO + "/contents/src/Login.java?ref=" + SHA, 200, "contents-file.json");
        GitHubReader reader = reader("");

        reader.commit(TEAM, SHA, Priority.ASKED);
        reader.commit(TEAM, "main", Priority.ASKED);
        reader.file(TEAM, SHA, "src/Login.java", Priority.ASKED);
        clock.advance(Duration.ofHours(5));
        reader.commit(TEAM, SHA, Priority.ASKED);
        reader.commit(TEAM, "main", Priority.ASKED);
        reader.file(TEAM, SHA, "src/Login.java", Priority.ASKED);

        assertEquals(1, stub.count(REPO + "/commits/" + SHA));
        assertEquals(1, stub.count(REPO + "/contents/src/Login.java?ref=" + SHA));
        assertEquals(2, stub.count(REPO + "/commits/main"));
    }

    @Test
    void anAnswerBiggerThanMaxAnswerKbIsRefusedWithOrWithoutItsLength() {
        properties.setMaxAnswerKb(16);
        byte[] big = ("[" + "\"x\",".repeat(9000) + "\"x\"]").getBytes(StandardCharsets.UTF_8);
        stub.answer(REPO + "/commits?per_page=30", request -> new GitHubStub.Answer(200, Map.of(), big, false));
        stub.answer(REPO + "/commits?per_page=31", request -> new GitHubStub.Answer(200, Map.of(), big, true));
        GitHubReader reader = reader("");

        refused(GitHubException.Code.TOO_LARGE, () -> reader.commits(TEAM, null, null, 30, Priority.ASKED));
        refused(GitHubException.Code.TOO_LARGE, () -> reader.commits(TEAM, null, null, 31, Priority.ASKED));
    }

    @Test
    void gitHubsLimitIsBusyUntilItsResetAndCarriesTheLastCopy() {
        Instant reset = clock.instant().plus(Duration.ofMinutes(26));
        stub.answer(REPO, request -> stub.count(REPO) == 1
                ? new GitHubStub.Answer(200, Map.of(), GitHubStub.fixture("repo.json"), false)
                : new GitHubStub.Answer(403, GitHubStub.pairs("x-ratelimit-remaining", "0", "x-ratelimit-reset",
                        String.valueOf(reset.getEpochSecond())), "{\"message\":\"API rate limit exceeded\"}".getBytes(StandardCharsets.UTF_8), false));
        GitHubReader reader = reader("");
        Instant copied = reader.repo(TEAM, Priority.ASKED).asOf();
        clock.advance(Duration.ofMinutes(11));

        GitHubException busy = refused(GitHubException.Code.BUSY, () -> reader.repo(TEAM, Priority.ASKED));

        assertEquals(900, busy.getRetryAfterSeconds());
        assertEquals("ocs-demo/comm-and-cap", ((GitHubData.Repo) busy.getLastCopy()).fullName());
        assertEquals(copied, busy.getAsOf());
        refused(GitHubException.Code.BUSY, () -> reader.languages(TEAM, Priority.ASKED));
        assertEquals(0, stub.count(REPO + "/languages"), "nothing more is asked until the reset");
    }

    @Test
    void aSecondaryLimitIsBusyForItsRetryAfterEvenWithRequestsLeft() {
        stub.answer(REPO, 403, null, "retry-after", "120", "x-ratelimit-remaining", "4000");
        GitHubException busy = refused(GitHubException.Code.BUSY, () -> reader(TOKEN).repo(TEAM, Priority.ASKED));
        assertEquals(120, busy.getRetryAfterSeconds());
        assertNull(busy.getLastCopy());
    }

    @Test
    void anOutageIsUnreachableAndCarriesTheLastCopy() {
        stub.answer(REPO, request -> stub.count(REPO) == 1
                ? new GitHubStub.Answer(200, Map.of(), GitHubStub.fixture("repo.json"), false)
                : new GitHubStub.Answer(502, Map.of(), "<html>Bad gateway</html>".getBytes(StandardCharsets.UTF_8), false));
        GitHubReader reader = reader("");
        reader.repo(TEAM, Priority.ASKED);
        clock.advance(Duration.ofMinutes(11));

        GitHubException down = refused(GitHubException.Code.UNREACHABLE, () -> reader.repo(TEAM, Priority.ASKED));
        assertEquals(60, down.getRetryAfterSeconds());
        assertTrue(down.getLastCopy() instanceof GitHubData.Repo);
    }

    @Test
    void whatGitHubNoLongerHasIsNotFoundAndItsCopyIsForgotten() {
        stub.answer(REPO, request -> stub.count(REPO) == 1
                ? new GitHubStub.Answer(200, Map.of(), GitHubStub.fixture("repo.json"), false)
                : new GitHubStub.Answer(404, Map.of(), "{\"message\":\"Not Found\"}".getBytes(StandardCharsets.UTF_8), false));
        GitHubReader reader = reader("");
        reader.repo(TEAM, Priority.ASKED);
        clock.advance(Duration.ofMinutes(11));

        GitHubException gone = refused(GitHubException.Code.NOT_FOUND, () -> reader.repo(TEAM, Priority.ASKED));
        assertNull(gone.getLastCopy());
    }

    @Test
    void turnedOffNothingIsAsked() {
        properties.setEnabled(false);
        refused(GitHubException.Code.OFF, () -> reader(TOKEN).repo(TEAM, Priority.ASKED));
        assertTrue(stub.asked.isEmpty());
    }

    @Test
    void onlyGitHubsApiOrAStandInOnThisMachineIsEverAsked() {
        for (String allowed : List.of("https://api.github.com", "https://api.github.com/", "http://127.0.0.1:8650",
                "http://localhost:49152")) {
            assertTrue(new GitHubApi(allowed, "").usable(), allowed);
        }
        for (String refusedBase : List.of("https://evil.example", "http://10.0.0.5:8080", "http://127.0.0.1",
                "https://api.github.com.evil.example", "http://127.0.0.1:8650/x", "file:///etc/passwd", "", "http://api.github.com",
                "https://user:pass@api.github.com", "https://github.example.edu/api/v3")) {
            assertFalse(new GitHubApi(refusedBase, "").usable(), refusedBase);
        }
        GitHubApi elsewhere = new GitHubApi("https://evil.example", TOKEN);
        GitHubReader reader = new GitHubReader(properties, elsewhere, new GitHubBudget(properties, true, clock),
                new GitHubCache(properties, clock), clock);
        refused(GitHubException.Code.OFF, () -> reader.repo(TEAM, Priority.ASKED));
    }

    @Test
    void commitsPullsAndIssuesAskOnlyWhatTheyNeed() {
        Instant since = Instant.parse("2026-12-10T00:00:00Z");
        stub.answer(REPO + "/commits?per_page=50&sha=main&since=2026-12-10T00%3A00%3A00Z", 200, "commits.json");
        stub.answer(REPO + "/pulls?state=all&sort=updated&direction=desc&per_page=20", 200, "pulls.json");
        stub.answer(REPO + "/issues?state=all&sort=updated&direction=desc&per_page=30&since=2026-12-10T00%3A00%3A00Z", 200, "issues.json");
        GitHubReader reader = reader("");

        assertEquals(3, reader.commits(TEAM, "main", since, 50, Priority.ASKED).value().size());
        assertEquals(2, reader.pulls(TEAM, "all", "updated", 20, Priority.ASKED).value().size());
        assertEquals(2, reader.issues(TEAM, since, "all", 30, Priority.ASKED).value().size());
        stub.answer(REPO + "/commits?per_page=100", 200, "commits.json");
        reader.commits(TEAM, null, null, 500, Priority.ASKED);
        assertEquals(1, stub.count(REPO + "/commits?per_page=100"), "GitHub sends at most 100 a page");
    }

    @Test
    void eachAnswerReadsGitHubsShape() {
        stub.answer(REPO + "/commits?per_page=30", 200, "commits.json");
        stub.answer(REPO + "/commits/" + SHA, 200, "commit.json");
        stub.answer(REPO + "/pulls?state=all&sort=updated&direction=desc&per_page=30", 200, "pulls.json");
        stub.answer(REPO + "/pulls/7", 200, "pull.json");
        stub.answer(REPO + "/pulls/7/files?per_page=40", 200, "pull-files.json");
        stub.answer(REPO + "/issues?state=all&sort=updated&direction=desc&per_page=30", 200, "issues.json");
        stub.answer(REPO + "/commits/" + SHA + "/check-runs?per_page=100", 200, "check-runs.json");
        stub.answer(REPO + "/languages", 200, "languages.json");
        stub.answer(REPO + "/readme", 200, "contents-file.json");
        stub.answer(REPO + "/contents/src/Login.java?ref=" + SHA, 200, "contents-file.json");
        stub.answer(REPO + "/contents/assets/logo.png?ref=" + SHA, 200, "contents-binary.json");
        stub.answer(REPO + "/contents/src?ref=" + SHA, 200, "contents-dir.json");
        stub.answer(REPO + "/contents/data/data.csv?ref=" + SHA, 200, "contents-too-big.json");
        GitHubReader reader = reader("");

        List<GitHubData.Commit> commits = reader.commits(TEAM, null, null, 30, Priority.ASKED).value();
        assertEquals(SHA, commits.get(0).sha());
        assertEquals("Fix the login form on phones (advice #3)", commits.get(1).message());
        assertEquals("callstudent2-gh", commits.get(1).author());
        assertNull(commits.get(2).author(), "a commit without a GitHub account");
        assertEquals(Instant.parse("2026-12-15T18:02:44Z"), commits.get(1).committedAt());
        assertEquals("https://github.com/ocs-demo/comm-and-cap/commit/" + SHA, commits.get(0).url());

        GitHubData.Commit one = reader.commit(TEAM, SHA, Priority.ASKED).value();
        assertEquals(52, one.additions());
        assertEquals(12, one.deletions());
        assertEquals("src/planner/WeekView.java", one.files().get(0).path());
        assertEquals("added", one.files().get(0).status());

        List<GitHubData.Pull> pulls = reader.pulls(TEAM, "all", "updated", 30, Priority.ASKED).value();
        assertEquals(7, pulls.get(0).number());
        assertFalse(pulls.get(0).merged());
        assertEquals(List.of("mentor-gh"), pulls.get(0).requestedReviewers());
        assertTrue(pulls.get(1).merged(), "merged_at says so in a list");
        assertNull(pulls.get(0).additions(), "a list doesn't count lines");

        GitHubData.Pull pull = reader.pull(TEAM, 7, Priority.ASKED).value();
        assertEquals(61, pull.additions());
        assertEquals(3, pull.changedFiles());
        assertEquals(SHA, pull.headSha());
        assertEquals("week-view", pull.headRef());
        assertEquals("main", pull.baseRef());

        List<GitHubData.ChangedFile> files = reader.pullFiles(TEAM, 7, 40, Priority.ASKED).value();
        assertEquals(3, files.size());
        assertEquals("docs/plan.md", files.get(2).previousPath());
        assertNull(files.get(2).patch());

        List<GitHubData.Issue> issues = reader.issues(TEAM, null, "all", 30, Priority.ASKED).value();
        assertEquals(List.of(9, 5), issues.stream().map(GitHubData.Issue::number).toList(), "pull requests are left out");
        assertTrue(issues.get(0).body().startsWith("Action: split the form"));
        assertEquals("", issues.get(1).body());

        GitHubData.Checks checks = reader.checkRuns(TEAM, SHA, Priority.ASKED).value();
        assertEquals("failing", checks.state());
        assertEquals(List.of("test"), checks.failing());

        assertEquals(List.of("Java", "JavaScript", "SCSS", "HTML"),
                reader.languages(TEAM, Priority.ASKED).value().stream().map(GitHubData.Language::name).toList());
        assertTrue(reader.hasReadme(TEAM, Priority.ASKED).value());
        assertFalse(reader.hasReadme(new GitHubRepoRef("ocs-demo", "nova"), Priority.ASKED).value(), "GitHub's 404");

        GitHubData.File file = reader.file(TEAM, SHA, "src/Login.java", Priority.ASKED).value();
        assertEquals("public class Login {\n    // two steps: name, then password\n}\n", file.text());
        assertFalse(file.binary());
        assertTrue(reader.file(TEAM, SHA, "assets/logo.png", Priority.ASKED).value().binary());
        assertNull(reader.file(TEAM, SHA, "assets/logo.png", Priority.ASKED).value().text());
        refused(GitHubException.Code.NOT_FOUND, () -> reader.file(TEAM, SHA, "src", Priority.ASKED));
        refused(GitHubException.Code.TOO_LARGE, () -> reader.file(TEAM, SHA, "data/data.csv", Priority.ASKED));
    }
}
