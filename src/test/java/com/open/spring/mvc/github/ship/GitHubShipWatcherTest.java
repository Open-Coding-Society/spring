package com.open.spring.mvc.github.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.capstone.andon.CapstoneTestTeams;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubException;

/**
 * Ship moments: while a team's call has someone in it and the team saved a public repo, the watcher reads the
 * default branch's commits, the recently closed pull requests and its head's checks, all at
 * BACKGROUND priority, and turns what is new since the call started into a moment: a merge, a push, or checks
 * that flipped. One banner at most every 20 seconds per call, a burst merged into one. The same on Galène and on
 * the mesh, since both publish the same lifecycle events.
 */
class GitHubShipWatcherTest {

    private ShowcaseFixture school;

    static Stream<Arguments> transports() {
        return Stream.of(Arguments.of("galene", (Supplier<CallTestStore>) CallTestStore::new),
                Arguments.of("mesh", (Supplier<CallTestStore>) CallTestStore::mesh));
    }

    @AfterEach
    void tearDown() {
        if (school != null) {
            school.close();
        }
    }

    private CallRoomEntity liveTeamCall(ShowcaseFixture fixture) {
        CallRoomEntity room = fixture.teamCall(CapstoneTestTeams.COMM, "ada");
        fixture.join(room, "ada");
        return room;
    }

    private Map<String, Object> state(CallRoomEntity room) {
        return school.watcher.stateOf(room.getRoomName()).orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> banner(Map<String, Object> state) {
        return (Map<String, Object>) state.get("banner");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> events(Map<String, Object> state) {
        return (List<Map<String, Object>>) state.get("events");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("transports")
    void aPullRequestMergedDuringTheCallBecomesOneBannerWithItsNumberAndTitle(String transport, Supplier<CallTestStore> store) {
        school = new ShowcaseFixture(store.get());
        school.github.push("a1", "Start the planner", school.now().minus(Duration.ofDays(1)));
        school.github.pulls.add(FakeShowcaseGitHub.merged(6, "Older work", school.now().minus(Duration.ofDays(2))));
        CallRoomEntity room = liveTeamCall(school);

        school.watcher.tick();
        assertEquals(0, state(room).get("seq"), "what was there before the call is the baseline");
        assertTrue(school.github.priorities.stream().allMatch(priority -> priority == Priority.BACKGROUND),
                "nobody waits for the watcher: every read is BACKGROUND");

        school.advance(Duration.ofSeconds(30));
        school.github.pulls.add(FakeShowcaseGitHub.merged(42, "Split the login form", school.now()));
        school.github.push("b2", "Split the login form (#42)", school.now());
        school.advance(Duration.ofSeconds(30));
        school.watcher.tick();

        Map<String, Object> state = state(room);
        assertEquals(1, state.get("seq"));
        assertEquals("merge", banner(state).get("kind"));
        assertEquals(42, banner(state).get("number"));
        assertEquals("Split the login form", banner(state).get("title"));
        assertEquals(FakeShowcaseGitHub.URL + "/pull/42", banner(state).get("url"));
        assertEquals(1, events(state).size(), "the squash commit is the merge, not a push of its own");
        assertEquals(6, state.get("holdSeconds"));
    }

    @Test
    void commitsPushedToTheDefaultBranchAreCountedAsOnePush() {
        school = new ShowcaseFixture();
        school.github.push("a1", "Start", school.now().minus(Duration.ofDays(1)));
        CallRoomEntity room = liveTeamCall(school);
        school.watcher.tick();

        school.advance(Duration.ofMinutes(1));
        school.github.push("c1", "Add the calendar", school.now().minus(Duration.ofHours(3)));
        school.github.push("c2", "Fix the header", school.now());
        school.github.push("c3", "Merge pull request #7 from ocs-demo/login-steps", school.now());
        school.github.push("c4", "Tidy the styles", school.now());
        school.watcher.tick();

        Map<String, Object> banner = banner(state(room));
        assertEquals("push", banner.get("kind"));
        assertEquals(3, banner.get("count"), "a commit made before the call but pushed now counts; a merge commit doesn't");
        assertEquals("main", banner.get("branch"));
    }

    @Test
    void checksMakeAMomentOnlyWhenTheyFlip() {
        school = new ShowcaseFixture();
        school.github.push("a1", "Start", school.now().minus(Duration.ofDays(1)));
        school.github.checks.put("a1", FakeShowcaseGitHub.checks("failure"));
        CallRoomEntity room = liveTeamCall(school);
        school.watcher.tick();
        assertEquals(0, state(room).get("seq"), "failing before the call is no news");

        school.advance(Duration.ofMinutes(1));
        school.github.push("a2", "Fix the test", school.now());
        school.github.checks.put("a2", FakeShowcaseGitHub.checks((String) null));
        school.watcher.tick();
        assertEquals(1, state(room).get("seq"), "the push");
        assertEquals("push", banner(state(room)).get("kind"));

        school.advance(Duration.ofMinutes(1));
        school.github.checks.put("a2", FakeShowcaseGitHub.checks("success"));
        school.watcher.tick();
        assertEquals(2, state(room).get("seq"));
        assertEquals("checks", banner(state(room)).get("kind"));
        assertEquals("passing", banner(state(room)).get("state"), "pending checks that settle are a flip");

        school.advance(Duration.ofMinutes(1));
        school.watcher.tick();
        assertEquals(2, state(room).get("seq"), "nothing new, nothing shown");

        school.advance(Duration.ofMinutes(1));
        school.github.push("a3", "Break the build", school.now());
        school.github.checks.put("a3", FakeShowcaseGitHub.checks("success", "failure"));
        school.watcher.tick();
        Map<String, Object> state = state(room);
        assertEquals(3, state.get("seq"));
        assertEquals("checks", banner(state).get("kind"), "a flip to failing outranks the push that caused it");
        assertEquals("failing", banner(state).get("state"));
        assertEquals(List.of("checks", "push", "checks", "push"),
                events(state).stream().map(event -> event.get("kind")).toList(), "every moment is kept, newest first");
    }

    @Test
    void checksThatTurnOnTheSameCommitShowToo() {
        school = new ShowcaseFixture();
        school.github.push("b1", "Start", school.now().minus(Duration.ofDays(1)));
        school.github.checks.put("b1", FakeShowcaseGitHub.checks("success"));
        CallRoomEntity room = liveTeamCall(school);
        school.watcher.tick();
        assertEquals(0, state(room).get("seq"));

        school.advance(Duration.ofMinutes(1));
        school.github.checks.put("b1", FakeShowcaseGitHub.checks("failure"));
        school.watcher.tick();
        assertEquals(1, state(room).get("seq"), "a re-run that fails on the same commit is news");
        assertEquals("failing", banner(state(room)).get("state"));

        school.advance(Duration.ofMinutes(1));
        school.github.checks.put("b1", FakeShowcaseGitHub.checks("success"));
        school.watcher.tick();
        assertEquals(2, state(room).get("seq"), "and so is the re-run that passes: Checks passing again");
        assertEquals("passing", banner(state(room)).get("state"));
        assertEquals(3, school.github.count("checks:b1"), "each look asks for the head's checks (with its ETag)");
    }

    @Test
    void aBurstWithinTwentySecondsWaitsAndArrivesAsOneBanner() {
        school = new ShowcaseFixture();
        school.settings.setWatchSeconds(5);
        CallRoomEntity room = liveTeamCall(school);
        school.watcher.tick();

        school.advance(Duration.ofSeconds(5));
        school.github.pulls.add(FakeShowcaseGitHub.merged(8, "Add the agenda", school.now()));
        school.watcher.tick();
        assertEquals(1, state(room).get("seq"));

        school.advance(Duration.ofSeconds(5));
        school.github.pulls.add(FakeShowcaseGitHub.merged(9, "Add the minutes", school.now()));
        school.github.pulls.add(FakeShowcaseGitHub.merged(10, "Add the timer", school.now()));
        school.watcher.tick();
        assertEquals(1, state(room).get("seq"), "a second banner within 20 seconds waits");

        school.advance(Duration.ofSeconds(16));
        school.watcher.tick();
        Map<String, Object> state = state(room);
        assertEquals(2, state.get("seq"));
        assertEquals("merge", banner(state).get("kind"));
        assertEquals(2, banner(state).get("count"), "the two merges arrive as \"2 pull requests merged\"");
        assertEquals(null, banner(state).get("number"));
        assertEquals(3, events(state).size());
    }

    @Test
    void theRoomKeepsItsLastFiveMomentsAndNoGitHubLogin() throws Exception {
        school = new ShowcaseFixture();
        CallRoomEntity room = liveTeamCall(school);
        school.watcher.tick();
        for (int i = 1; i <= 7; i++) {
            school.advance(Duration.ofSeconds(30));
            school.github.pulls.add(FakeShowcaseGitHub.merged(20 + i, "Change " + i, school.now()));
            school.watcher.tick();
        }

        Map<String, Object> state = state(room);
        assertEquals(7, state.get("seq"));
        assertEquals(List.of(27, 26, 25, 24, 23), events(state).stream().map(event -> event.get("number")).toList());
        String json = new ObjectMapper().writeValueAsString(state);
        assertFalse(json.contains("a-student-login"), json);
        assertTrue(json.getBytes().length < new GitHubShipSection(school.watcher).maxBytes(), json);
    }

    @Test
    void aLongTitleIsCutWithAnEllipsis() {
        school = new ShowcaseFixture();
        CallRoomEntity room = liveTeamCall(school);
        school.watcher.tick();
        school.advance(Duration.ofSeconds(30));
        school.github.pulls.add(FakeShowcaseGitHub.merged(11, "x".repeat(200), school.now()));
        school.watcher.tick();

        String title = (String) banner(state(room)).get("title");
        assertEquals(GitHubShipWatcher.TITLE_MAX, title.length());
        assertTrue(title.endsWith("…"), title);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("transports")
    void itStopsWhenTheCallEmptiesAndForgetsItWhenTheCallEnds(String transport, Supplier<CallTestStore> store) {
        school = new ShowcaseFixture(store.get());
        CallRoomEntity room = liveTeamCall(school);
        school.join(room, "niko");
        school.watcher.tick();
        assertTrue(school.watcher.isWatching(room.getRoomName()));

        school.leave(room, "niko");
        assertTrue(school.watcher.isWatching(room.getRoomName()), "someone is still in the call");
        school.leave(room, "ada");
        assertFalse(school.watcher.isWatching(room.getRoomName()), "an empty call isn't watched");
        school.finish();
        assertTrue(school.watcher.stateOf(room.getRoomName()).isEmpty(), "the call's moments go with it");
    }

    @Test
    void itWatchesOnlyATeamsCallWithARepoAndOnlyWhenBackgroundReadsMayRun() {
        school = new ShowcaseFixture();
        CallRoomEntity noRepo = school.teamCall(CapstoneTestTeams.JARVIS, "rory");
        school.join(noRepo, "rory");
        CallRoomEntity course = school.courseRoom("CSA");
        school.join(course, "avery");
        assertFalse(school.watcher.isWatching(noRepo.getRoomName()), "Jarvis3000 saved no repo");
        assertFalse(school.watcher.isWatching(course.getRoomName()), "a course room is no team's call");

        school.github.live = false;
        CallRoomEntity team = liveTeamCall(school);
        assertFalse(school.watcher.isWatching(team.getRoomName()), "without githubLive there are no ship moments");
        school.watcher.tick();
        assertTrue(school.github.asked.isEmpty(), "and GitHub is asked nothing");
    }

    @Test
    void itWatchesAtMostWatchCallsAtOnceNewestFirst() {
        school = new ShowcaseFixture();
        school.settings.setWatchCalls(1);
        school.advice.setRepo(CapstoneTestTeams.JARVIS, "ocs-demo/nova", "rory", school.now());
        CallRoomEntity older = school.teamCall(CapstoneTestTeams.JARVIS, "rory");
        school.join(older, "rory");
        school.advance(Duration.ofMinutes(1));
        CallRoomEntity newer = liveTeamCall(school);

        assertFalse(school.watcher.isWatching(older.getRoomName()));
        assertTrue(school.watcher.isWatching(newer.getRoomName()));
    }

    @Test
    void githubBusyOrDownSkipsATickAndThePrivateRepoStopsTheWatch() {
        school = new ShowcaseFixture();
        CallRoomEntity room = liveTeamCall(school);
        school.watcher.tick();

        school.github.refuse = new GitHubException(GitHubException.Code.BUSY, 1200);
        school.advance(Duration.ofSeconds(30));
        school.github.pulls.add(FakeShowcaseGitHub.merged(12, "Ship it", school.now()));
        school.watcher.tick();
        assertEquals(0, state(room).get("seq"));

        school.github.refuse = null;
        school.advance(Duration.ofMinutes(1));
        school.watcher.tick();
        assertEquals(1, state(room).get("seq"), "the merge arrives on the next tick that can read");

        school.github.refuse = new GitHubException(GitHubException.Code.REPO_PRIVATE);
        school.advance(Duration.ofMinutes(1));
        school.watcher.tick();
        assertFalse(school.watcher.isWatching(room.getRoomName()), "a private repo is never watched");
    }

    @Test
    void theTeamsTvGetsTheSectionFromTheStartOfTheWatchSoItPlaysTheFirstMoment() {
        school = new ShowcaseFixture();
        CallRoomEntity room = liveTeamCall(school);
        GitHubShipFeedSection feed = new GitHubShipFeedSection(school.watcher, school.school.teams);
        school.watcher.tick();
        Map<?, ?> before = (Map<?, ?>) feed.feedFor(room, school.now(), false).orElseThrow();
        assertEquals(0, before.get("seq"), "a TV that loads before any moment sees seq 0");
        assertNull(before.get("banner"), "and no banner yet");

        school.advance(Duration.ofSeconds(30));
        school.github.pulls.add(FakeShowcaseGitHub.merged(42, "Split the login form", school.now()));
        school.watcher.tick();
        Map<?, ?> after = (Map<?, ?>) feed.feedFor(room, school.now(), false).orElseThrow();
        assertEquals(1, after.get("seq"), "so the first merge is a seq it hasn't seen, and it plays");
        assertEquals("merge", ((Map<?, ?>) after.get("banner")).get("kind"));
    }

    @Test
    void theCourseTvShowsATeamAsShippedForShipRowSecondsAfterAMerge() {
        school = new ShowcaseFixture();
        CallRoomEntity room = liveTeamCall(school);
        CallRoomEntity course = school.courseRoom("CSA");
        GitHubShipFeedSection feed = new GitHubShipFeedSection(school.watcher, school.school.teams);
        school.watcher.tick();
        assertTrue(feed.feedFor(course, school.now(), false).isEmpty(), "nothing shipped yet");

        school.advance(Duration.ofSeconds(30));
        school.github.push("d1", "Tidy", school.now());
        school.watcher.tick();
        assertTrue(feed.feedFor(course, school.now(), false).isEmpty(), "a push isn't SHIPPED");

        school.advance(Duration.ofSeconds(30));
        school.github.pulls.add(FakeShowcaseGitHub.merged(42, "Split the login form", school.now()));
        school.watcher.tick();
        Map<?, ?> shipped = (Map<?, ?>) feed.feedFor(course, school.now(), false).orElseThrow();
        assertEquals(60, shipped.get("rowSeconds"));
        List<?> teams = (List<?>) shipped.get("teams");
        assertEquals(1, teams.size());
        assertEquals("OCS Comm and Cap", ((Map<?, ?>) teams.get(0)).get("team"));
        assertEquals(42, ((Map<?, ?>) teams.get(0)).get("number"));

        Map<?, ?> roomTv = (Map<?, ?>) feed.feedFor(room, school.now(), false).orElseThrow();
        assertEquals("merge", ((Map<?, ?>) roomTv.get("banner")).get("kind"), "the team's own TV plays the banner");

        school.advance(Duration.ofSeconds(61));
        assertTrue(feed.feedFor(course, school.now(), false).isEmpty(), "after ship-row-seconds the row flips back");
    }
}
