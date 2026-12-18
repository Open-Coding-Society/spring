package com.open.spring.mvc.github.ship;

import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/**
 * What pages know about the showcase (GET /api/calls/settings and /settings/public): githubShip when ship
 * moments run (githubLive's rule: GitHub on, and the school's token or calls.github.background-without-token),
 * githubReady and githubTimelapse when GitHub may be asked at all.
 */
@Configuration
public class GitHubShowcaseSettings {

    /** One switch, read each time a page asks. */
    record Setting(String key, Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    @Bean
    CallFeatureSetting githubShipSetting(ShowcaseGitHub github) {
        return new Setting("githubShip", github::live);
    }

    @Bean
    CallFeatureSetting githubReadySetting(ShowcaseGitHub github) {
        return new Setting("githubReady", github::on);
    }

    @Bean
    CallFeatureSetting githubTimelapseSetting(ShowcaseGitHub github) {
        return new Setting("githubTimelapse", github::on);
    }
}
