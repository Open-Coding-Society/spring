package com.open.spring.mvc.github.brief;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.open.spring.mvc.calls.ManualCallScheduler;
import com.open.spring.mvc.github.GitHubApi;
import com.open.spring.mvc.github.GitHubBudget;
import com.open.spring.mvc.github.GitHubCache;
import com.open.spring.mvc.github.GitHubProperties;
import com.open.spring.mvc.github.GitHubReader;

/** The two switches the GitHub loop's pages read: githubBrief (the lobby panels) and githubRadar (the lounge refreshes). */
class GitHubLoopSettingsTest {

    private final ManualCallScheduler.TestClock clock = new ManualCallScheduler().clock;
    private final GitHubProperties properties = new GitHubProperties();

    private Map<String, Object> switches(String token) {
        GitHubApi api = new GitHubApi("https://api.github.com", token);
        GitHubBudget budget = new GitHubBudget(properties, api.hasToken(), clock);
        GitHubReader reader = new GitHubReader(properties, api, budget, new GitHubCache(properties, clock), clock);
        Map<String, Object> out = new LinkedHashMap<>();
        GitHubLoopSettings.of(reader, budget).forEach(setting -> out.put(setting.key(), setting.value()));
        return out;
    }

    @Test
    void withoutATokenTheBriefShowsAndTheRadarRefreshesOnlyWhenAsked() {
        assertEquals(Map.of("githubBrief", true, "githubRadar", false), switches(""));
    }

    @Test
    void theSchoolsTokenLetsTheRadarRefreshByItself() {
        assertEquals(Map.of("githubBrief", true, "githubRadar", true), switches("ghp_fixtureToken0123456789abcdefghijklmnop"));
    }

    @Test
    void turningGitHubOffTurnsBothOff() {
        properties.setEnabled(false);
        assertEquals(Map.of("githubBrief", false, "githubRadar", false), switches("ghp_x"));
    }
}
