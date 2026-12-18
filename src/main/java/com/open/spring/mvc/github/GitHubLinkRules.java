package com.open.spring.mvc.github;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a GitHub link a person gave, exactly as the pages' GitHubLinks.parse does (the shared fixture
 * src/test/resources/github/github-links.json holds both to the same answers): https only, github.com or
 * www.github.com, <owner>.github.io for a GitHub Pages site, or gist.github.com; no user name, port, space,
 * control character or backslash anywhere. A repo, an issue, a pull request (its files and commits pages read
 * as the pull request), a commit, or a file (blob) with its lines; everything else is refused. Nothing a person
 * typed goes further than this: callers build GitHub addresses from the parts it returns.
 */
public final class GitHubLinkRules {

    private static final int MAX_LINK = 2048;
    private static final Pattern HEAD = Pattern.compile("^(?i:https)://([^/?#]*)(.*)$", Pattern.DOTALL);
    private static final Pattern PAGES_HOST = Pattern.compile("([a-z0-9](?:[a-z0-9-]{0,38}))\\.github\\.io");
    private static final Pattern NUMBER = Pattern.compile("[0-9]{1,9}");
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{7,40}");
    private static final Pattern BLOB_REF = Pattern.compile("[A-Za-z0-9._-]{1,200}");
    private static final Pattern LINES = Pattern.compile("L([0-9]{1,7})(?:-L([0-9]{1,7}))?");
    private static final Pattern GIST = Pattern.compile("^/(?:([A-Za-z0-9-]{1,39})/)?([0-9a-f]{6,64})(?:[/?#].*)?$", Pattern.DOTALL);
    // Account pages that look like owner/name but aren't repos.
    private static final Set<String> NOT_OWNERS = Set.of("orgs", "settings", "marketplace", "features", "topics",
            "collections", "sponsors", "notifications", "explore", "login");

    private GitHubLinkRules() {
    }

    /** The link's parts, or empty for anything GitHubLinks.parse would refuse. */
    public static Optional<GitHubLink> parse(String raw) {
        String text = trim(raw);
        if (text.isEmpty() || text.length() > MAX_LINK) {
            return Optional.empty();
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c <= 0x20 || c == 0x7F || c == '\\') {
                return Optional.empty();
            }
        }
        Matcher head = HEAD.matcher(text);
        if (!head.matches()) {
            return Optional.empty();
        }
        String host = head.group(1).toLowerCase(Locale.ROOT);
        String rest = head.group(2);
        if (host.equals("github.com") || host.equals("www.github.com")) {
            return onGitHub(new Parts(rest));
        }
        if (host.equals("gist.github.com")) {
            return gist(rest);
        }
        Matcher pages = PAGES_HOST.matcher(host);
        return pages.matches() ? pages(pages.group(1), new Parts(rest)) : Optional.empty();
    }

    /** The link's parts, or LINK_NOT_ALLOWED. */
    public static GitHubLink require(String raw) {
        return parse(raw).orElseThrow(() -> new GitHubException(GitHubException.Code.LINK_NOT_ALLOWED));
    }

    /** The link's parts when it is of this kind (blob, pull...), or LINK_NOT_ALLOWED. */
    public static GitHubLink require(String raw, String kind) {
        GitHubLink link = require(raw);
        if (!link.kind().equals(kind)) {
            throw new GitHubException(GitHubException.Code.LINK_NOT_ALLOWED);
        }
        return link;
    }

    // What String.prototype.trim would take off that matters here: spaces and control characters at the ends.
    private static String trim(String raw) {
        if (raw == null) {
            return "";
        }
        int start = 0;
        int end = raw.length();
        while (start < end && raw.charAt(start) <= 0x20) {
            start++;
        }
        while (end > start && raw.charAt(end - 1) <= 0x20) {
            end--;
        }
        return raw.substring(start, end);
    }

    /** A link's path, query (after ?) and fragment (after #); query and fragment are null when absent. */
    private record Parts(String path, String query, String fragment) {
        Parts(String rest) {
            this(pathOf(rest), queryOf(rest), fragmentOf(rest));
        }

        private static int end(String rest) {
            int question = rest.indexOf('?');
            int hash = rest.indexOf('#');
            if (question < 0) {
                return hash < 0 ? rest.length() : hash;
            }
            return hash < 0 ? question : Math.min(question, hash);
        }

        private static String pathOf(String rest) {
            return rest.substring(0, end(rest));
        }

        private static String queryOf(String rest) {
            int question = rest.indexOf('?');
            int hash = rest.indexOf('#');
            if (question < 0 || (hash >= 0 && hash < question)) {
                return null;
            }
            return rest.substring(question + 1, hash < 0 ? rest.length() : hash);
        }

        private static String fragmentOf(String rest) {
            int hash = rest.indexOf('#');
            return hash < 0 ? null : rest.substring(hash + 1);
        }
    }

    private static Optional<GitHubLink> onGitHub(Parts parts) {
        if (!parts.path().startsWith("/")) {
            return Optional.empty();
        }
        String[] names = parts.path().substring(1).split("/", -1);
        if (names.length < 2) {
            return Optional.empty();
        }
        String owner = names[0];
        String repo = names[1];
        if (!GitHubRepoRef.isOwner(owner) || NOT_OWNERS.contains(owner.toLowerCase(Locale.ROOT))
                || !GitHubRepoRef.isName(repo) || repo.endsWith(".git")) {
            return Optional.empty();
        }
        String base = "https://github.com/" + owner + "/" + repo;
        boolean bare = names.length == 2 || (names.length == 3 && names[2].isEmpty());
        if (bare) {
            return parts.query() == null && parts.fragment() == null
                    ? Optional.of(new GitHubLink("repo", owner, repo, null, null, null, null, null, null, null, null, base))
                    : Optional.empty();
        }
        String what = names[2];
        String id = names.length > 3 ? names[3] : "";
        return switch (what) {
            case "issues", "pull" -> {
                if (!NUMBER.matcher(id).matches() || Integer.parseInt(id) < 1) {
                    yield Optional.empty();
                }
                int number = Integer.parseInt(id);
                String kind = what.equals("pull") ? "pull" : "issue";
                yield Optional.of(new GitHubLink(kind, owner, repo, number, null, null, null, null, null, null, null,
                        base + "/" + what + "/" + number));
            }
            case "commit" -> SHA.matcher(id).matches()
                    ? Optional.of(new GitHubLink("commit", owner, repo, null, id, null, null, null, null, null, null,
                            base + "/commit/" + id))
                    : Optional.empty();
            case "blob" -> blob(owner, repo, names, parts);
            default -> Optional.empty();
        };
    }

    private static Optional<GitHubLink> blob(String owner, String repo, String[] names, Parts parts) {
        if (names.length < 5) {
            return Optional.empty();
        }
        String ref = names[3];
        if (!BLOB_REF.matcher(ref).matches() || ref.equals(".") || ref.contains("..")) {
            return Optional.empty();
        }
        List<String> path = new ArrayList<>();
        List<String> encoded = new ArrayList<>();
        for (int i = 4; i < names.length; i++) {
            String name = GitHubPaths.decodeOrNull(names[i]);
            if (name == null || !GitHubPaths.isFileName(name)) {
                return Optional.empty();
            }
            path.add(name);
            encoded.add(GitHubPaths.encode(name));
        }
        if (parts.query() != null && !parts.query().equals("plain=1")) {
            return Optional.empty();
        }
        Integer start = null;
        Integer end = null;
        if (parts.fragment() != null) {
            Matcher lines = LINES.matcher(parts.fragment());
            if (!lines.matches()) {
                return Optional.empty();
            }
            int first = Integer.parseInt(lines.group(1));
            int last = lines.group(2) == null ? first : Integer.parseInt(lines.group(2));
            if (first < 1 || last < 1) {
                return Optional.empty();
            }
            start = Math.min(first, last);
            end = Math.max(first, last);
        }
        boolean plain = parts.query() != null;
        String url = "https://github.com/" + owner + "/" + repo + "/blob/" + ref + "/" + String.join("/", encoded)
                + (plain ? "?plain=1" : "")
                + (start == null ? "" : "#L" + start + (end.equals(start) ? "" : "-L" + end));
        return Optional.of(new GitHubLink("blob", owner, repo, null, null, ref, String.join("/", path), start, end, plain,
                null, url));
    }

    private static Optional<GitHubLink> pages(String owner, Parts parts) {
        String path = parts.path().isEmpty() ? "/" : parts.path();
        if (!path.startsWith("/")) {
            return Optional.empty();
        }
        String[] names = path.substring(1).split("/", -1);
        for (int i = 0; i < names.length; i++) {
            String name = GitHubPaths.decodeOrNull(names[i]);
            boolean last = i == names.length - 1;
            if (name == null || (names[i].isEmpty() && !last) || name.equals(".") || name.equals("..")) {
                return Optional.empty();
            }
        }
        String first = names[0];
        String repo;
        if (first.isEmpty()) {
            repo = owner + ".github.io";
        } else if (GitHubRepoRef.isName(first)) {
            repo = first;
        } else {
            return Optional.empty();
        }
        String url = "https://" + owner + ".github.io" + path
                + (parts.query() == null ? "" : "?" + parts.query())
                + (parts.fragment() == null ? "" : "#" + parts.fragment());
        return Optional.of(new GitHubLink("pages", owner, repo, null, null, null, path, null, null, null, null, url));
    }

    private static Optional<GitHubLink> gist(String rest) {
        Matcher gist = GIST.matcher(rest);
        if (!gist.matches()) {
            return Optional.empty();
        }
        String owner = gist.group(1);
        String id = gist.group(2);
        return Optional.of(new GitHubLink("gist", owner, null, null, null, null, null, null, null, null, id,
                "https://gist.github.com/" + (owner == null ? "" : owner + "/") + id));
    }
}
