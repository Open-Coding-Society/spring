package com.open.spring.mvc.github.ship;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One ship moment, as the call's pages and its TV read it: a merge (its number, title and link), a push (how
 * many commits, to which branch) or checks that flipped (passing again, or failing). Never a GitHub login: the
 * words are the pages' (data/github_showcase.yml), these are only the facts.
 */
record ShipEvent(String kind, int count, Integer number, String title, String url, String branch, String state, Instant at) {

    static final String MERGE = "merge";
    static final String PUSH = "push";
    static final String CHECKS = "checks";

    // Which moment a banner shows when several arrive together: a merge, then checks that flipped, then a push.
    private static final List<String> RANK = List.of(MERGE, CHECKS, PUSH);

    static ShipEvent merge(int number, String title, String url, Instant at) {
        return new ShipEvent(MERGE, 1, number, title, url, null, null, at);
    }

    static ShipEvent push(int count, String branch, String url, Instant at) {
        return new ShipEvent(PUSH, count, null, null, url, branch, null, at);
    }

    static ShipEvent checks(String state, String branch, Instant at) {
        return new ShipEvent(CHECKS, 1, null, null, null, branch, state, at);
    }

    /**
     * What one banner shows for moments that arrived together: the most important kind, and when there are
     * several of it, one line for all of them ("2 pull requests merged", "5 commits pushed to main").
     */
    static ShipEvent bannerOf(List<ShipEvent> together) {
        String top = together.stream().map(ShipEvent::kind).min(Comparator.comparingInt(RANK::indexOf)).orElseThrow();
        List<ShipEvent> same = together.stream().filter(event -> event.kind().equals(top)).toList();
        ShipEvent newest = same.get(same.size() - 1);
        if (same.size() == 1 || CHECKS.equals(top)) {
            return newest;
        }
        if (PUSH.equals(top)) {
            int commits = same.stream().mapToInt(ShipEvent::count).sum();
            return push(commits, newest.branch(), newest.url(), newest.at());
        }
        return new ShipEvent(MERGE, same.size(), null, null, null, null, null, newest.at());
    }

    Map<String, Object> view() {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("kind", kind);
        view.put("count", count);
        view.put("number", number);
        view.put("title", title);
        view.put("url", url);
        view.put("branch", branch);
        view.put("state", state);
        view.put("at", at == null ? null : at.toString());
        return view;
    }
}
