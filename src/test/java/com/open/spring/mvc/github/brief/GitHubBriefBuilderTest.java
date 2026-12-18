package com.open.spring.mvc.github.brief;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.open.spring.mvc.github.GitHubData;

/**
 * The brief made from what GitHub answered (GitHubBriefBuilder.compose and ActionMarkers): what counts as shipped,
 * opened and waiting since a time, the 120-character cut of a commit's first line, and the action markers that tie a
 * team room's Next steps line to the issue opened from it.
 */
class GitHubBriefBuilderTest {

    private static final Instant NOW = Instant.parse("2026-11-22T12:00:00Z");
    private static final Instant SINCE = Instant.parse("2026-11-17T23:10:00Z");
    private static final String URL = "https://github.com/ocs-demo/comm-and-cap";

    private static GitHubData.Commit commit(String sha, String message, String login, String at) {
        return new GitHubData.Commit(sha, message, login, Instant.parse(at), URL + "/commit/" + sha, null, null, null);
    }

    private static GitHubData.Pull pull(int number, String state, boolean draft, String created, String merged,
            List<String> reviewers, List<String> labels) {
        return new GitHubData.Pull(number, "Pull " + number, state, draft, merged != null, "callstudent1",
                Instant.parse(created), Instant.parse(created), merged == null ? null : Instant.parse(merged),
                merged == null ? null : Instant.parse(merged), "a".repeat(40), "branch", "main", URL + "/pull/" + number,
                reviewers, null, null, null, null, labels);
    }

    private static GitHubData.Issue issue(int number, String state, String body, String created, String closed) {
        return new GitHubData.Issue(number, "Issue " + number, state, body, "callstudent1", Instant.parse(created),
                Instant.parse(created), closed == null ? null : Instant.parse(closed), URL + "/issues/" + number);
    }

    private static GitHubData.Checks checks(String... conclusions) {
        List<GitHubData.CheckRun> runs = new java.util.ArrayList<>();
        for (int i = 0; i < conclusions.length; i++) {
            String conclusion = conclusions[i];
            runs.add(new GitHubData.CheckRun("check" + i, conclusion == null ? "in_progress" : "completed", conclusion, URL));
        }
        return new GitHubData.Checks(runs.size(), runs);
    }

    /** Other lanes build a pull request without labels (their tests' fakes); it reads as one with none. */
    @Test
    void aPullRequestMadeWithoutLabelsHasNone() {
        GitHubData.Pull made = new GitHubData.Pull(7, "Pull 7", "open", false, false, "callstudent1",
                Instant.parse("2026-12-01T10:00:00Z"), Instant.parse("2026-12-01T10:00:00Z"), null, null, "a".repeat(40),
                "branch", "main", URL + "/pull/7", List.of("callmentor"), null, null, null, null);
        assertEquals(List.of(), made.labels());
    }

    @Test
    void aCommitsFirstLineIsCutTo120CharactersAndTheRecentAreTheNewestEight() {
        String longLine = "x".repeat(150);
        List<GitHubData.Commit> commits = new java.util.ArrayList<>();
        commits.add(commit("1234567890abcdef1234567890abcdef12345678", longLine + "\n\nbody", "callstudent1", "2026-11-22T09:00:00Z"));
        for (int i = 0; i < 9; i++) {
            commits.add(commit("abcdef" + i + "000000000000000000000000000000000", "Line " + i, i % 2 == 0 ? "callstudent2" : null,
                    "2026-11-21T09:00:00Z"));
        }
        GitHubBriefBuilder.Brief brief = GitHubBriefBuilder.compose(12, "ocs-demo/comm-and-cap", SINCE, NOW, NOW, 3, commits,
                List.of(), List.of(), checks());

        assertEquals(10, brief.commits().count());
        assertEquals(8, brief.commits().recent().size());
        String cut = brief.commits().recent().get(0).message();
        assertEquals(120, cut.length());
        assertTrue(cut.endsWith("…"), cut);
        assertEquals("1234567", brief.commits().recent().get(0).sha7());
        assertEquals("callstudent2", brief.commits().authors().get(0).login(), "the most commits first");
        assertEquals(5, brief.commits().authors().get(0).count());
        assertEquals(2, brief.commits().authors().size(), "a commit without an account has no author to list");
        assertNull(brief.commits().recent().get(2).login());
        assertTrue(brief.commits().authors().get(0).recent().size() <= 3);
    }

    @Test
    void shippedOpenedAndWaitingAreCountedFromSinceAndWaitingIsOldestFirst() {
        List<GitHubData.Pull> pulls = List.of(
                pull(8, "open", false, "2026-11-21T15:00:00Z", null, List.of(), List.of()),
                pull(7, "open", false, "2026-11-06T12:00:00Z", null, List.of("callmentor"), List.of()),
                pull(4, "open", false, "2026-11-18T10:00:00Z", null, List.of(), List.of("mentor-review")),
                pull(6, "closed", false, "2026-11-15T10:00:00Z", "2026-11-19T18:00:00Z", List.of(), List.of()),
                pull(5, "closed", false, "2026-11-05T10:00:00Z", "2026-11-10T10:00:00Z", List.of(), List.of()),
                pull(10, "open", true, "2026-11-01T10:00:00Z", null, List.of(), List.of()));
        GitHubBriefBuilder.Brief brief = GitHubBriefBuilder.compose(12, "ocs-demo/comm-and-cap", SINCE, NOW, NOW, 3, List.of(),
                pulls, List.of(), checks("success"));

        assertEquals(List.of(6), brief.pulls().merged().stream().map(GitHubBriefBuilder.Merged::number).toList());
        assertEquals(List.of(8, 4), brief.pulls().opened().stream().map(GitHubBriefBuilder.Opened::number).toList());
        assertEquals(List.of(7, 4), brief.pulls().waiting().stream().map(GitHubBriefBuilder.Waiting::number).toList(),
                "open three days or more, oldest first, and never a draft");
        assertEquals(16, brief.pulls().waiting().get(0).days());
        assertEquals(4, brief.pulls().waiting().get(1).days());
        assertEquals("passing", brief.checks().state());
    }

    @Test
    void theChecksSayFailingWithTheNamesPendingWhileRunningAndNoneWithoutRuns() {
        assertEquals("failing", GitHubBriefBuilder.checkState(checks("success", "failure")).state());
        assertEquals(List.of("check1"), GitHubBriefBuilder.checkState(checks("success", "failure")).failing());
        assertEquals("pending", GitHubBriefBuilder.checkState(checks("success", null)).state());
        assertEquals("none", GitHubBriefBuilder.checkState(checks()).state());
        assertEquals("none", GitHubBriefBuilder.checkState(null).state());
    }

    @Test
    void issuesCountOpenedAndClosedSinceAndTheirMarkersBecomeTheTeamsActions() {
        List<GitHubData.Issue> issues = List.of(
                issue(14, "open", "", "2026-11-21T08:00:00Z", null),
                issue(13, "open", "<!-- ocs-action:13:0123456789 -->", "2026-11-19T08:00:00Z", null),
                issue(12, "closed", "From the call.\n\n<!-- ocs-action:12:5e6f7a8b9c -->", "2026-11-18T01:00:00Z", "2026-11-20T10:00:00Z"),
                issue(15, "open", "Again.\n\n<!--ocs-action:12:5e6f7a8b9c-->", "2026-11-18T02:00:00Z", null),
                issue(11, "open", "<!-- ocs-action:12:a1b2c3d4e5 -->", "2026-11-18T00:30:00Z", null),
                issue(3, "closed", "", "2026-10-01T08:00:00Z", "2026-11-01T08:00:00Z"));
        GitHubBriefBuilder.Brief brief = GitHubBriefBuilder.compose(12, "ocs-demo/comm-and-cap", SINCE, NOW, NOW, 3, List.of(),
                List.of(), issues, checks());

        assertEquals(1, brief.issues().closed());
        assertEquals(5, brief.issues().opened());
        assertEquals(List.of("a1b2c3d4e5", "5e6f7a8b9c"), brief.actions().stream().map(GitHubBriefBuilder.Action::key).toList());
        assertEquals(12, brief.actions().get(1).issue().number(), "the first issue opened for a line is its issue");
        assertEquals("closed", brief.actions().get(1).issue().state());
    }

    @Test
    void anIssueOpenedFromTheMinutesWhileTheCallStillRanIsStillItsLinesIssue() {
        // Opened an hour before the call ended (since), from the minutes posted during it: an action, but not opened since.
        List<GitHubData.Issue> issues = List.of(
                issue(16, "open", "<!-- ocs-action:12:0a1b2c3d4e -->", "2026-11-17T22:10:00Z", null));
        GitHubBriefBuilder.Brief brief = GitHubBriefBuilder.compose(12, "ocs-demo/comm-and-cap", SINCE, NOW, NOW, 3, List.of(),
                List.of(), issues, checks());

        assertEquals(List.of("0a1b2c3d4e"), brief.actions().stream().map(GitHubBriefBuilder.Action::key).toList());
        assertEquals(0, brief.issues().opened());
        assertEquals("2026-11-17T20:10:00Z", brief.actionsSince(), "the issues are read from three hours before since");
        assertEquals(brief.actionsSince(), brief.asStale().actionsSince());
    }

    @Test
    void aMarkerCountsOnlyWithThisTeamsIdAndTenHexCharacters() {
        Map<String, GitHubData.Issue> found = ActionMarkers.scan(List.of(
                issue(1, "open", "<!-- ocs-action:12:a1b2c3d4e5 -->", "2026-11-18T00:30:00Z", null),
                issue(2, "open", "<!-- ocs-action:120:b1b2c3d4e5 -->", "2026-11-18T00:30:00Z", null),
                issue(3, "open", "<!-- ocs-action:12:C1B2C3D4E5 -->", "2026-11-18T00:30:00Z", null),
                issue(4, "open", "<!-- ocs-action:12:d1b2c3d4e -->", "2026-11-18T00:30:00Z", null),
                issue(5, "open", "ocs-action:12:e1b2c3d4e5", "2026-11-18T00:30:00Z", null),
                issue(6, "open", null, "2026-11-18T00:30:00Z", null)), 12);

        assertEquals(List.of("a1b2c3d4e5"), List.copyOf(found.keySet()));
        assertFalse(ActionMarkers.scan(List.of(), 12).containsKey("a1b2c3d4e5"));
    }
}
