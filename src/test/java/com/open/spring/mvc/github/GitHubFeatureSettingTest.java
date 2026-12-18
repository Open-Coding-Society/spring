package com.open.spring.mvc.github;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.open.spring.mvc.calls.ManualCallScheduler;
import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/** The two switches call pages read: github (reads may happen) and githubLive (background reads may too). */
class GitHubFeatureSettingTest {

    private final ManualCallScheduler.TestClock clock = new ManualCallScheduler().clock;
    private final GitHubProperties properties = new GitHubProperties();

    private Map<String, Object> switches(String baseUrl, String token) {
        GitHubApi api = new GitHubApi(baseUrl, token);
        GitHubBudget budget = new GitHubBudget(properties, api.hasToken(), clock);
        GitHubReader reader = new GitHubReader(properties, api, budget, new GitHubCache(properties, clock), clock);
        Map<String, Object> out = new LinkedHashMap<>();
        List<CallFeatureSetting> settings = GitHubFeatureSetting.of(reader, budget);
        settings.forEach(setting -> out.put(setting.key(), setting.value()));
        return out;
    }

    @Test
    void withoutATokenReadsHappenButNothingWatchesInTheBackground() {
        assertEquals(Map.of("github", true, "githubLive", false), switches("https://api.github.com", ""));
    }

    @Test
    void theSchoolsTokenTurnsOnLiveFeaturesAndPagesLearnOnlyThat() {
        Map<String, Object> on = switches("https://api.github.com", "ghp_fixtureToken0123456789abcdefghijklmnop");
        assertEquals(Map.of("github", true, "githubLive", true), on);
        on.values().forEach(value -> assertEquals(Boolean.class, value.getClass()));
    }

    @Test
    void aSettingMayAllowBackgroundReadsWithoutAToken() {
        properties.setBackgroundWithoutToken(true);
        assertEquals(Map.of("github", true, "githubLive", true), switches("https://api.github.com", ""));
    }

    @Test
    void oneSettingTurnsEveryGitHubFeatureOff() {
        properties.setEnabled(false);
        assertEquals(Map.of("github", false, "githubLive", false), switches("https://api.github.com", "ghp_x"));
        properties.setEnabled(true);
        assertEquals(Map.of("github", false, "githubLive", false), switches("https://github.example.edu/api/v3", "ghp_x"),
                "a GitHub OCS may not ask is off too");
    }
}
