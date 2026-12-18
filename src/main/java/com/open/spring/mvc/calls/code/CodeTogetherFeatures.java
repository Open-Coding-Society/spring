package com.open.spring.mvc.calls.code;

import java.util.List;
import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/**
 * What the call pages read about working on code together (GET /api/calls/settings): walkthrough (GitHub reads
 * are on), sites, sitesStudents and pair (Booleans, also signed out), and walk.min-interval-ms and
 * board.tv-cards (numbers, signed in only).
 */
@Configuration
public class CodeTogetherFeatures {

    record Setting(String key, Supplier<Object> read) implements CallFeatureSetting {
        @Override
        public Object value() {
            return read.get();
        }
    }

    /** The settings over these properties; tests add them with CallTestStore.with. */
    public static List<CallFeatureSetting> of(Supplier<Boolean> gitHubOn, CallSiteSettings sites, CallWalkSettings walk,
            CallBoardSettings board) {
        return List.of(
                new Setting("walkthrough", gitHubOn::get),
                new Setting("sites", sites::isEnabled),
                new Setting("sitesStudents", () -> sites.isEnabled() && sites.isStudents()),
                new Setting("pair", () -> true),
                new Setting("walk.min-interval-ms", walk::getMinIntervalMs),
                new Setting("board.tv-cards", board::getTvCards));
    }

    private static List<CallFeatureSetting> all(CallGitHubShares shares, CallSiteSettings sites, CallWalkSettings walk,
            CallBoardSettings board) {
        return of(shares::on, sites, walk, board);
    }

    @Bean
    CallFeatureSetting walkthroughOn(CallGitHubShares shares, CallSiteSettings sites, CallWalkSettings walk, CallBoardSettings board) {
        return all(shares, sites, walk, board).get(0);
    }

    @Bean
    CallFeatureSetting sitesOn(CallGitHubShares shares, CallSiteSettings sites, CallWalkSettings walk, CallBoardSettings board) {
        return all(shares, sites, walk, board).get(1);
    }

    @Bean
    CallFeatureSetting sitesStudents(CallGitHubShares shares, CallSiteSettings sites, CallWalkSettings walk, CallBoardSettings board) {
        return all(shares, sites, walk, board).get(2);
    }

    @Bean
    CallFeatureSetting pairOn(CallGitHubShares shares, CallSiteSettings sites, CallWalkSettings walk, CallBoardSettings board) {
        return all(shares, sites, walk, board).get(3);
    }

    @Bean
    CallFeatureSetting walkInterval(CallGitHubShares shares, CallSiteSettings sites, CallWalkSettings walk, CallBoardSettings board) {
        return all(shares, sites, walk, board).get(4);
    }

    @Bean
    CallFeatureSetting boardTvCards(CallGitHubShares shares, CallSiteSettings sites, CallWalkSettings walk, CallBoardSettings board) {
        return all(shares, sites, walk, board).get(5);
    }
}
