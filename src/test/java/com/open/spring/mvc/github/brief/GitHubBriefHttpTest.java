package com.open.spring.mvc.github.brief;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.open.spring.mvc.calls.CallAttendanceEntity;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.github.GitHubStub;

/**
 * GET /api/github/brief/{groupId}: what a team did on GitHub since its last call, for the team, its approved
 * mentors and staff. Four reads at most, through the kit's cache; refusals are the kit's codes, and a busy or
 * unreachable GitHub answers with the last brief it could make.
 */
class GitHubBriefHttpTest {

    private static final String PATH = "/api/github/brief/12";
    private static final Instant TUESDAY_CALL_END = Instant.parse("2026-11-17T23:10:00Z");

    private GitHubBriefFixture github;

    @BeforeEach
    void setUp() {
        github = new GitHubBriefFixture();
        github.room(12, Instant.parse("2026-11-17T22:15:00Z"), TUESDAY_CALL_END);
    }

    @AfterEach
    void tearDown() {
        github.close();
    }

    @Test
    void aTeamMemberReadsWhatTheTeamDidSinceItsLastCall() throws Exception {
        github.send(get(PATH), "callstudent1").andExpect(status().isOk())
                .andExpect(jsonPath("$.repo").value("ocs-demo/comm-and-cap"))
                .andExpect(jsonPath("$.since").value("2026-11-17T23:10:00Z"))
                .andExpect(jsonPath("$.actionsSince").value("2026-11-17T20:10:00Z"))
                .andExpect(jsonPath("$.stale").value(false))
                .andExpect(jsonPath("$.asOf").exists())
                .andExpect(jsonPath("$.commits.count").value(10))
                .andExpect(jsonPath("$.commits.authors[0].login").value("callstudent1"))
                .andExpect(jsonPath("$.commits.authors[0].count").value(5))
                .andExpect(jsonPath("$.commits.recent.length()").value(8))
                .andExpect(jsonPath("$.commits.recent[0].sha7").value("c0ffee0"))
                .andExpect(jsonPath("$.commits.recent[0].message").value("Add the planner's week view"))
                .andExpect(jsonPath("$.pulls.merged[0].number").value(6))
                .andExpect(jsonPath("$.pulls.merged.length()").value(1))
                .andExpect(jsonPath("$.pulls.waiting[0].number").value(7))
                .andExpect(jsonPath("$.pulls.waiting[0].days").value(16))
                .andExpect(jsonPath("$.issues.closed").value(1))
                .andExpect(jsonPath("$.checks.state").value("failing"))
                .andExpect(jsonPath("$.checks.failing[0]").value("test"))
                .andExpect(jsonPath("$.actions.length()").value(2))
                .andExpect(jsonPath("$.actions[0].key").value("a1b2c3d4e5"))
                .andExpect(jsonPath("$.actions[0].issue.number").value(11))
                .andExpect(jsonPath("$.actions[0].issue.state").value("open"))
                .andExpect(jsonPath("$.actions[1].issue.state").value("closed"));
        List<String> asked = github.gitHub.asked.stream().map(GitHubStub.Asked::target).toList();
        assertTrue(asked.stream().anyMatch(target -> target.contains("/commits?") && target.contains("since=2026-11-17T23%3A10%3A00Z")),
                asked.toString());
        assertTrue(asked.stream().anyMatch(target -> target.contains("/issues?") && target.contains("since=2026-11-17T20%3A10%3A00Z")),
                "the issues from three hours before, so one opened while the call ran is found: " + asked);
        assertTrue(asked.size() <= 5, "the repo answer (the default branch) and four reads: " + asked);

        github.send(get(PATH), "callstudent2").andExpect(status().isOk());
        assertEquals(asked.size(), github.gitHub.asked.size(), "the second brief is the copies kept for cache-minutes");
    }

    @Test
    void theTeamsApprovedMentorAndStaffReadItAndNoOneElse() throws Exception {
        github.send(get(PATH), "callmentor").andExpect(status().isOk()).andExpect(jsonPath("$.repo").value("ocs-demo/comm-and-cap"));
        github.send(get(PATH), "callteacher").andExpect(status().isOk());
        int asked = github.gitHub.asked.size();

        github.send(get(PATH), "callmentor2").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_THE_TEAM"));
        github.send(get(PATH), "callstudent3").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("NOT_ON_THE_TEAM"));
        github.send(get("/api/github/brief/14"), "callmentor").andExpect(status().isForbidden());
        github.send(get(PATH), null).andExpect(status().isUnauthorized());
        assertEquals(asked, github.gitHub.asked.size(), "refused people cost GitHub nothing");
    }

    @Test
    void sinceIsClampedToTheLongestBriefAndWithoutACallItIsAWeek() throws Exception {
        github.send(get(PATH + "?since=2026-01-01T00:00:00Z"), "callstudent1").andExpect(status().isOk())
                .andExpect(jsonPath("$.since").value("2026-10-23T12:00:00Z"));
        github.send(get(PATH + "?since=2026-11-20T09:41:27Z"), "callstudent1").andExpect(status().isOk())
                .andExpect(jsonPath("$.since").value("2026-11-20T09:41:00Z"));
        github.send(get(PATH + "?since=2027-01-01T00:00:00Z"), "callstudent1").andExpect(status().isOk())
                .andExpect(jsonPath("$.since").value("2026-11-22T12:00:00Z"));
        github.send(get(PATH + "?since=yesterday"), "callstudent1").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("BAD_SINCE"));

        github.send(get("/api/github/brief/13"), "callstudent3").andExpect(status().isOk())
                .andExpect(jsonPath("$.since").value("2026-11-15T12:00:00Z"));
    }

    @Test
    void duringACallTheBriefStartsWhenThePeopleOfTheLastOneLeft() throws Exception {
        CallRoomEntity room = github.room(13, Instant.parse("2026-11-22T11:30:00Z"), null);
        CallAttendanceEntity left = new CallAttendanceEntity();
        left.setCallRoomId(room.getId());
        left.setJoinedAt(Instant.parse("2026-11-18T20:00:00Z"));
        left.setLeftAt(Instant.parse("2026-11-18T21:02:00Z"));
        CallAttendanceEntity now = new CallAttendanceEntity();
        now.setCallRoomId(room.getId());
        now.setJoinedAt(Instant.parse("2026-11-22T11:31:00Z"));
        now.setLeftAt(Instant.parse("2026-11-22T11:40:00Z"));
        github.calls.attendance.save(left);
        github.calls.attendance.save(now);

        github.send(get("/api/github/brief/13"), "callstudent3").andExpect(status().isOk())
                .andExpect(jsonPath("$.since").value("2026-11-18T21:02:00Z"));
    }

    @Test
    void aGroupThatHasntSavedARepoIsToldWhereToAddIt() throws Exception {
        github.send(get("/api/github/brief/20"), "callteacher").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("GITHUB_NO_REPO"));
    }

    @Test
    void aPrivateRepoIsRefusedEvenWithTheSchoolsToken() throws Exception {
        github.withToken("ghp_fixtureToken0123456789abcdefghijklmnop");
        github.gitHub.answer(GitHubBriefFixture.COMM, request -> GitHubBriefFixture.answer("repo-private.json"));

        github.send(get(PATH), "callstudent1").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.reason").value("GITHUB_REPO_PRIVATE"));
        assertEquals(0, github.gitHub.asked.stream().filter(request -> request.target().contains("/commits")).count(),
                "nothing in it is read");
    }

    @Test
    void whenGitHubsLimitIsUsedUpThePageGetsTheLastBriefAndWhenToTryAgain() throws Exception {
        github.send(get(PATH), "callstudent1").andExpect(status().isOk());
        String firstAsOf = github.calls.scheduler.clock.instant().toString();
        github.calls.scheduler.clock.advance(Duration.ofMinutes(11));
        Instant reset = github.calls.scheduler.clock.instant().plus(Duration.ofMinutes(20));
        github.gitHub.fallback(request -> new GitHubStub.Answer(403,
                GitHubStub.pairs("x-ratelimit-remaining", "0", "x-ratelimit-reset", String.valueOf(reset.getEpochSecond())),
                "{\"message\":\"API rate limit exceeded\"}".getBytes(StandardCharsets.UTF_8), false));

        github.send(get(PATH), "callstudent1").andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1200"))
                .andExpect(jsonPath("$.reason").value("GITHUB_BUSY"))
                .andExpect(jsonPath("$.stale").value(true))
                .andExpect(jsonPath("$.asOf").value(firstAsOf))
                .andExpect(jsonPath("$.copy.stale").value(true))
                .andExpect(jsonPath("$.copy.repo").value("ocs-demo/comm-and-cap"))
                .andExpect(jsonPath("$.copy.pulls.waiting[0].number").value(7));
    }

    @Test
    void anOutageWithoutACopyIsUnreachableWithoutAnyCopy() throws Exception {
        github.gitHub.fallback(request -> new GitHubStub.Answer(502, Map.of(), "<html>down</html>".getBytes(StandardCharsets.UTF_8), false));

        github.send(get(PATH), "callstudent1").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.reason").value("GITHUB_UNREACHABLE"))
                .andExpect(jsonPath("$.copy").doesNotExist());
    }

    @Test
    void turnedOffNoOneReadsAndGitHubIsNeverAsked() throws Exception {
        github.properties.setEnabled(false);
        github.send(get(PATH), "callstudent1").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("GITHUB_OFF"));
        assertEquals(0, github.gitHub.asked.size());
    }
}
