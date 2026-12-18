package com.open.spring.mvc.github;

import java.util.List;
import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/**
 * What call pages know about GitHub (GET /api/calls/settings and /settings/public): two switches and nothing else.
 * github is true when calls.github.enabled is on and the reader has a GitHub it may ask; githubLive is true when
 * background reads (ship moments, the radar, the timelapse) may run as well, which needs the school's token or
 * calls.github.background-without-token. Whether a token is set is all a page can learn about it.
 */
@Configuration
public class GitHubFeatureSetting {

    /** One switch, read from the reader and the budget each time a page asks. */
    record Setting(String key, Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    /** Both switches; tests add them with CallTestStore.with. */
    public static List<CallFeatureSetting> of(GitHubReader reader, GitHubBudget budget) {
        return List.of(
                new Setting("github", reader::on),
                new Setting("githubLive", () -> reader.on() && budget.backgroundAllowed()));
    }

    @Bean
    CallFeatureSetting githubSetting(GitHubReader reader, GitHubBudget budget) {
        return of(reader, budget).get(0);
    }

    @Bean
    CallFeatureSetting githubLiveSetting(GitHubReader reader, GitHubBudget budget) {
        return of(reader, budget).get(1);
    }
}
