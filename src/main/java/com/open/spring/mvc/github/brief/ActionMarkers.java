package com.open.spring.mvc.github.brief;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.open.spring.mvc.github.GitHubData;

/**
 * The markers that tie a team room's Next steps line to the GitHub issue a student opened from it. "Open as issue"
 * fills the issue's body with <!-- ocs-action:<groupId>:<key> -->, where key is the first ten hex characters of
 * SHA-256 of "<minutes record id>:<line index>:<text>", made in the browser. OCS stores nothing: the minutes line and
 * the marker are the link, and the brief finds the markers in the issue bodies it already read.
 */
public final class ActionMarkers {

    private static final Pattern MARKER = Pattern.compile("<!--\\s*ocs-action:(\\d{1,18}):([0-9a-f]{10})\\s*-->");

    private ActionMarkers() {
    }

    /**
     * This team's markers, key to issue, in the order of the issues' numbers. A key in two issues (a line opened
     * twice) belongs to the first one opened, the lowest number; another team's markers are left out.
     */
    public static Map<String, GitHubData.Issue> scan(List<GitHubData.Issue> issues, long groupId) {
        Map<String, GitHubData.Issue> found = new LinkedHashMap<>();
        issues.stream().sorted(Comparator.comparingInt(GitHubData.Issue::number)).forEach(issue -> {
            String body = issue.body();
            if (body == null) {
                return;
            }
            Matcher marker = MARKER.matcher(body);
            while (marker.find()) {
                if (marker.group(1).equals(Long.toString(groupId))) {
                    found.putIfAbsent(marker.group(2), issue);
                }
            }
        });
        return found;
    }
}
