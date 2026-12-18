package com.open.spring.mvc.github.brief;

import java.util.List;
import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;
import com.open.spring.mvc.github.GitHubBudget;
import com.open.spring.mvc.github.GitHubReader;

/**
 * What call pages know about the GitHub loop (GET /api/calls/settings and /settings/public): githubBrief is true when
 * the reader has a GitHub it may ask, so the lobby's Previously on and Your standup mount; githubRadar is true when
 * background reads may run as well, so the mentor lounge refreshes Waiting on you by itself.
 */
@Configuration
public class GitHubLoopSettings {

    record Setting(String key, Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    /** Both switches; tests add them with CallTestStore.with. */
    public static List<CallFeatureSetting> of(GitHubReader reader, GitHubBudget budget) {
        return List.of(
                new Setting("githubBrief", reader::on),
                new Setting("githubRadar", () -> reader.on() && budget.backgroundAllowed()));
    }

    @Bean
    CallFeatureSetting githubBriefSetting(GitHubReader reader, GitHubBudget budget) {
        return of(reader, budget).get(0);
    }

    @Bean
    CallFeatureSetting githubRadarSetting(GitHubReader reader, GitHubBudget budget) {
        return of(reader, budget).get(1);
    }
}
