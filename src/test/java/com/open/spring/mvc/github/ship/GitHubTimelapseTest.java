package com.open.spring.mvc.github.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.capstone.andon.CapstoneTestTeams;
import com.open.spring.mvc.github.GitHubBudget.Priority;

/**
 * Built in public: a team's commits each week since capstone.timelapse.since (or August 1 of the school year),
 * with its totals, counted on the school's calendar so a week that crosses a clock change still starts on
 * Monday. The classroom TV shows it as a signage slide only once a teacher turns it on for the class, and its
 * feed holds team names and counts, never a person.
 */
class GitHubTimelapseTest {

    private static final ZoneId LA = ZoneId.of("America/Los_Angeles");

    private ShowcaseFixture school;

    @BeforeEach
    void setUp() {
        school = new ShowcaseFixture();
    }

    @AfterEach
    void tearDown() {
        school.close();
    }

    @Test
    void weeksStartOnMondayOnTheSchoolsCalendarAcrossTheClockChange() {
        // Sunday November 1, 2026 is when the clocks go back in Los Angeles.
        LocalDate since = LocalDate.of(2026, 10, 21);
        List<Instant> commits = List.of(
                Instant.parse("2026-10-21T16:00:00Z"), // Wednesday of the first week
                Instant.parse("2026-11-02T07:30:00Z"), // Sunday Nov 1, 11:30 PM in LA: still week two
                Instant.parse("2026-11-02T08:30:00Z"), // Monday Nov 2, 12:30 AM in LA: week three
                Instant.parse("2026-10-20T16:00:00Z")); // before since: left out

        List<GitHubTimelapseWeeks.Week> weeks = GitHubTimelapseWeeks.count(since, LocalDate.of(2026, 11, 4), commits, LA);

        assertEquals(List.of(LocalDate.of(2026, 10, 19), LocalDate.of(2026, 10, 26), LocalDate.of(2026, 11, 2)),
                weeks.stream().map(GitHubTimelapseWeeks.Week::start).toList());
        assertEquals(List.of(1, 1, 1), weeks.stream().map(GitHubTimelapseWeeks.Week::commits).toList());
    }

    @Test
    void sinceIsAugustFirstOfTheSchoolYearUnlessSet() {
        CapstoneTimelapseProperties settings = new CapstoneTimelapseProperties();
        assertEquals(LocalDate.of(2026, 8, 1), settings.start(LocalDate.of(2026, 12, 16)));
        assertEquals(LocalDate.of(2026, 8, 1), settings.start(LocalDate.of(2027, 3, 2)));
        assertEquals(LocalDate.of(2026, 8, 1), settings.start(LocalDate.of(2026, 8, 1)));
        settings.setSince("2026-09-02");
        assertEquals(LocalDate.of(2026, 9, 2), settings.start(LocalDate.of(2026, 12, 16)));
    }

    @Test
    void aTeamsTimelapseCountsEveryPageAndItsMergedPullRequests() {
        school.timelapse.setSince("2026-09-02");
        Instant first = Instant.parse("2026-09-07T18:00:00Z");
        for (int i = 0; i < 250; i++) {
            school.github.push("s" + i, "Work " + i, first.plus(Duration.ofHours(6L * i)));
        }
        school.github.pulls.add(FakeShowcaseGitHub.merged(3, "Old", Instant.parse("2026-08-20T18:00:00Z")));
        school.github.pulls.add(FakeShowcaseGitHub.merged(4, "Planner", Instant.parse("2026-09-20T18:00:00Z")));
        school.github.pulls.add(FakeShowcaseGitHub.closedUnmerged(5, "Abandoned", Instant.parse("2026-10-01T18:00:00Z")));

        Map<String, Object> timelapse = school.timelapses.forGroup(CapstoneTestTeams.COMM, Priority.ASKED);

        assertEquals(250, timelapse.get("commits"));
        assertEquals(1, timelapse.get("merged"), "only pull requests merged since since");
        assertEquals("2026-09-02", timelapse.get("since"));
        assertEquals(false, timelapse.get("partial"));
        assertEquals(3, school.github.count("commits:1") + school.github.count("commits:2") + school.github.count("commits:3"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> weeks = (List<Map<String, Object>>) timelapse.get("weeks");
        assertEquals("2026-08-31", weeks.get(0).get("start"));
        assertEquals(250, weeks.stream().mapToInt(week -> (Integer) week.get("commits")).sum());
    }

    @Test
    void itReadsAtMostTimelapsePagesAndSaysWhenTheCountIsPartial() {
        school.settings.setTimelapsePages(2);
        for (int i = 0; i < 250; i++) {
            school.github.push("s" + i, "Work " + i, Instant.parse("2026-09-07T18:00:00Z").plus(Duration.ofHours(6L * i)));
        }

        Map<String, Object> timelapse = school.timelapses.forGroup(CapstoneTestTeams.COMM, Priority.ASKED);

        assertEquals(200, timelapse.get("commits"));
        assertEquals(true, timelapse.get("partial"));
    }

    @Test
    void itIsKeptForTimelapseHours() {
        school.github.push("s1", "Work", Instant.parse("2026-09-07T18:00:00Z"));
        school.timelapses.forGroup(CapstoneTestTeams.COMM, Priority.ASKED);
        school.advance(Duration.ofHours(5));
        school.timelapses.forGroup(CapstoneTestTeams.COMM, Priority.ASKED);
        assertEquals(1, school.github.count("commits:1"));
        school.advance(Duration.ofHours(2));
        school.timelapses.forGroup(CapstoneTestTeams.COMM, Priority.ASKED);
        assertEquals(2, school.github.count("commits:1"));
    }

    @Test
    void theClassTvGetsTheSlideOnlyOnceATeacherTurnsItOnWithNoNames() throws Exception {
        school.github.push("s1", "Work", Instant.parse("2026-09-07T18:00:00Z"));
        CallRoomEntity course = school.courseRoom("CSA");
        CallRoomEntity team = school.teamCall(CapstoneTestTeams.COMM, "ada");
        GitHubTimelapseFeedSection feed = new GitHubTimelapseFeedSection(school.timelapses);

        assertTrue(feed.feedFor(course, school.now(), false).isEmpty(), "off until a teacher adds it");
        school.screens.set("CSA", true);
        assertTrue(feed.feedFor(course, school.now(), false).isEmpty(), "a TV poll never waits for GitHub");
        assertTrue(school.github.asked.isEmpty());

        school.timelapses.refresh();
        assertTrue(school.github.priorities.stream().allMatch(priority -> priority == Priority.BACKGROUND));
        Map<?, ?> slide = (Map<?, ?>) feed.feedFor(course, school.now(), false).orElseThrow();
        List<?> teams = (List<?>) slide.get("teams");
        assertEquals(1, teams.size(), "Jarvis3000 saved no repo");
        assertEquals("OCS Comm and Cap", ((Map<?, ?>) teams.get(0)).get("team"));
        String json = new ObjectMapper().writeValueAsString(slide);
        assertFalse(json.contains("a-student-login"), json);
        assertTrue(json.getBytes().length < feed.maxFeedBytes(), json);
        assertTrue(feed.feedFor(team, school.now(), false).isEmpty(), "a team's own TV has no class slide");

        school.screens.set("CSA", false);
        assertTrue(feed.feedFor(course, school.now(), false).isEmpty());
    }

    @Test
    void withoutBackgroundReadsTheSlideKeepsItsLastCopyOrLeavesTheTeamOut() {
        school.github.push("s1", "Work", Instant.parse("2026-09-07T18:00:00Z"));
        school.screens.set("CSA", true);
        school.github.live = false;
        school.timelapses.refresh();
        assertTrue(school.github.asked.isEmpty(), "no token: no reads nobody asked for");

        school.timelapses.forGroup(CapstoneTestTeams.COMM, Priority.ASKED);
        CallRoomEntity course = school.courseRoom("CSA");
        assertEquals(1, ((List<?>) ((Map<?, ?>) new GitHubTimelapseFeedSection(school.timelapses)
                .feedFor(course, school.now(), false).orElseThrow()).get("teams")).size(), "the copy a person's read left");
    }

    @Test
    void theRouteIsForTheTeamAndTheSwitchIsForTeachers() throws Exception {
        MockMvc mvc = school.mvc();
        school.github.push("s1", "Work", Instant.parse("2026-09-07T18:00:00Z"));
        school.send(mvc, get("/api/github/timelapse/12"), "ada").andExpect(status().isOk())
                .andExpect(jsonPath("$.groupId").value(12))
                .andExpect(jsonPath("$.team").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.commits").value(1));
        school.send(mvc, get("/api/github/timelapse/12"), "rory").andExpect(status().isForbidden());
        school.send(mvc, get("/api/github/timelapse/13"), "rory").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("GITHUB_NO_REPO"));

        school.send(mvc, get("/api/github/timelapse/course/CSA"), "avery").andExpect(status().isOk())
                .andExpect(jsonPath("$.course").value("CSA")).andExpect(jsonPath("$.on").value(false));
        school.send(mvc, put("/api/github/timelapse/course/csa").contentType(MediaType.APPLICATION_JSON).content("{\"on\":true}"),
                "avery").andExpect(status().isOk()).andExpect(jsonPath("$.course").value("CSA")).andExpect(jsonPath("$.on").value(true));
        assertTrue(school.screens.isOn("CSA"));
        school.send(mvc, put("/api/github/timelapse/course/CSA").contentType(MediaType.APPLICATION_JSON).content("{\"on\":false}"),
                "ada").andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_ALLOWED"));
        school.send(mvc, get("/api/github/timelapse/course/CSA"), "callmentor").andExpect(status().isForbidden());
        school.send(mvc, put("/api/github/timelapse/course/NOPE").contentType(MediaType.APPLICATION_JSON).content("{\"on\":true}"),
                "avery").andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("COURSE_NOT_FOUND"));
        assertTrue(school.screens.isOn("CSA"));
    }

    @Test
    void theSwitchKeepsAtMostTwentyClassesAndForgetsOnRestart() {
        GitHubTimelapseScreens screens = new GitHubTimelapseScreens();
        List<String> on = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            screens.set("C" + i, true);
            on.add("C" + i);
        }
        assertEquals(20, screens.courses().size());
        assertFalse(new GitHubTimelapseScreens().isOn("C1"), "kept in memory, like the screens' channels");
    }
}
