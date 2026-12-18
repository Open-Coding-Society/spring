package com.open.spring.mvc.github.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;
import com.open.spring.mvc.github.GitHubApi;
import com.open.spring.mvc.github.GitHubBudget;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubCache;
import com.open.spring.mvc.github.GitHubProperties;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubRepoRef;
import com.open.spring.mvc.github.GitHubStub;

/**
 * The showcase reads through the kit's own GitHubReader (its cache, ETags and budget), here in front of a stand-in
 * GitHub: the default branch's commits, closed pull requests and a head's checks. Until the reader reads pages of
 * commits, readsPages() says so and a second page is never asked for. githubShip follows githubLive's rule.
 */
class ShowcaseGitHubReaderTest {

    private static final GitHubRepoRef REPO = GitHubRepoRef.parse("ocs-demo/comm-and-cap");
    private static final String PATH = "/repos/ocs-demo/comm-and-cap";

    private final GitHubStub gitHub = new GitHubStub();
    private final GitHubProperties properties = new GitHubProperties();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-16T20:00:00Z"), ZoneOffset.UTC);

    @AfterEach
    void tearDown() {
        gitHub.close();
    }

    private ShowcaseGitHubReader reader(String token) {
        GitHubApi api = new GitHubApi(gitHub.baseUrl(), token);
        GitHubBudget budget = new GitHubBudget(properties, api.hasToken(), clock);
        return new ShowcaseGitHubReader(new GitHubReader(properties, api, budget, new GitHubCache(properties, clock), clock), budget);
    }

    @Test
    void theWatchersReadsAreTheKitsOwnReads() {
        gitHub.answer(PATH + "/commits?per_page=30&sha=main", 200, "commits.json");
        gitHub.answer(PATH + "/pulls?state=closed&sort=updated&direction=desc&per_page=10", 200, "pulls.json");
        gitHub.answer(PATH + "/commits/main/check-runs?per_page=100", 200, "check-runs.json");
        ShowcaseGitHubReader reader = reader("ghp_fixtureToken0123456789abcdefghijklmnop");
        gitHub.answer(PATH, 200, "repo.json");

        assertFalse(reader.commits(REPO, "main", null, 30, 1, Priority.BACKGROUND).value().isEmpty());
        assertFalse(reader.pulls(REPO, "closed", "updated", 10, Priority.BACKGROUND).value().isEmpty());
        assertTrue(reader.checks(REPO, "main", Priority.BACKGROUND).value().total() > 0);
        assertEquals(1, gitHub.count(PATH + "/commits?per_page=30&sha=main"));
        assertTrue(gitHub.asked.stream().allMatch(request -> "GET".equals(request.method())));
    }

    @Test
    void untilTheReaderReadsPagesOnlyTheFirstPageIsAskedFor() {
        ShowcaseGitHubReader reader = reader("");
        assertFalse(reader.readsPages());
        assertThrows(IllegalArgumentException.class, () -> reader.commits(REPO, null, null, 100, 2, Priority.ASKED));
        assertTrue(gitHub.asked.isEmpty());
    }

    @Test
    void githubShipIsOnWithTheSchoolsTokenAndOffWithoutIt() {
        assertEquals(Map.of("githubShip", true, "githubReady", true, "githubTimelapse", true),
                settings(reader("ghp_fixtureToken0123456789abcdefghijklmnop")));
        assertEquals(Map.of("githubShip", false, "githubReady", true, "githubTimelapse", true), settings(reader("")));
        properties.setBackgroundWithoutToken(true);
        assertEquals(true, settings(reader("")).get("githubShip"), "calls.github.background-without-token lets it run");
        properties.setEnabled(false);
        assertEquals(Map.of("githubShip", false, "githubReady", false, "githubTimelapse", false), settings(reader("")));
    }

    private static Map<String, Object> settings(ShowcaseGitHub github) {
        GitHubShowcaseSettings settings = new GitHubShowcaseSettings();
        List<CallFeatureSetting> all = List.of(settings.githubShipSetting(github), settings.githubReadySetting(github),
                settings.githubTimelapseSetting(github));
        return Map.of(all.get(0).key(), all.get(0).value(), all.get(1).key(), all.get(1).value(), all.get(2).key(),
                all.get(2).value());
    }
}
