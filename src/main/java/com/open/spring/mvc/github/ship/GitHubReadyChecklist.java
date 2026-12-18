package com.open.spring.mvc.github.ship;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.open.spring.mvc.github.GitHubData;

/**
 * Ready for Night at the Museum? Six checks a team can fix on GitHub, read only from GitHub's own fields
 * (Spring never visits the team's site): a README, a description, a homepage or GitHub Pages, the default
 * branch's checks passing (or none at all), a push within capstone.ready.stale-days, and no pull request open
 * longer than capstone.ready.pr-days. Each item carries the facts its advice needs; the words are the page's.
 */
public final class GitHubReadyChecklist {

    /** One check: its id, whether it passes, and the facts the page words its advice with. */
    public record Item(String id, boolean ok, Map<String, Object> detail) {}

    private static final Pattern WEB_ADDRESS = Pattern.compile("https?://[^\\s\"<>]{1,500}", Pattern.CASE_INSENSITIVE);
    private static final int FAILING_NAMED = 3;

    private GitHubReadyChecklist() {
    }

    public static List<Item> check(GitHubData.Repo repo, boolean hasReadme, GitHubData.Checks checks,
            List<GitHubData.Pull> open, Instant now, int staleDays, int prDays) {
        List<Item> items = new ArrayList<>();
        items.add(new Item("readme", hasReadme, Map.of()));
        items.add(new Item("description", repo.description() != null && !repo.description().isBlank(), Map.of()));
        boolean homepage = repo.hasPages() || (repo.homepage() != null && WEB_ADDRESS.matcher(repo.homepage().trim()).matches());
        items.add(new Item("homepage", homepage, Map.of()));
        items.add(checksItem(checks, repo.defaultBranch()));
        items.add(pushedItem(repo.pushedAt(), now, staleDays));
        items.add(pullsItem(open, now, prDays));
        return items;
    }

    private static Item checksItem(GitHubData.Checks checks, String branch) {
        String state = checks == null ? "none" : checks.state();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("state", state);
        detail.put("branch", branch);
        detail.put("failing", checks == null ? List.of() : checks.failing().stream().limit(FAILING_NAMED).toList());
        return new Item("checks", "passing".equals(state) || "none".equals(state), detail);
    }

    private static Item pushedItem(Instant pushedAt, Instant now, int staleDays) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("days", pushedAt == null ? null : Math.max(0, Duration.between(pushedAt, now).toDays()));
        boolean recent = pushedAt != null && !pushedAt.isBefore(now.minus(Duration.ofDays(staleDays)));
        return new Item("pushed", recent, detail);
    }

    private static Item pullsItem(List<GitHubData.Pull> open, Instant now, int prDays) {
        Instant tooOld = now.minus(Duration.ofDays(prDays));
        List<GitHubData.Pull> old = open.stream().filter(pull -> pull.createdAt() != null && pull.createdAt().isBefore(tooOld))
                .sorted(Comparator.comparing(GitHubData.Pull::createdAt)).toList();
        Map<String, Object> detail = new LinkedHashMap<>();
        if (!old.isEmpty()) {
            detail.put("number", old.get(0).number());
            detail.put("days", Duration.between(old.get(0).createdAt(), now).toDays());
        }
        detail.put("count", old.size());
        return new Item("pulls", old.isEmpty(), detail);
    }
}
