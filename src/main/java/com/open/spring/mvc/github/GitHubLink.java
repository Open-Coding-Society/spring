package com.open.spring.mvc.github;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A GitHub link as GitHubLinkRules read it. kind is repo, issue, pull, commit, blob, pages or gist; the other
 * parts are set for the kinds that have them (number for issue and pull, sha for commit, ref, path, lines and
 * plain for blob, path for pages, gistId for gist). url is the link rebuilt from those parts alone.
 */
public record GitHubLink(String kind, String owner, String repo, Integer number, String sha, String ref, String path,
        Integer startLine, Integer endLine, Boolean plain, String gistId, String url) {

    /** The repo this link is in (not for a gist or a GitHub Pages site). */
    public GitHubRepoRef repoRef() {
        if ("gist".equals(kind) || "pages".equals(kind)) {
            throw new GitHubException(GitHubException.Code.LINK_NOT_ALLOWED);
        }
        return new GitHubRepoRef(owner, repo);
    }

    /** The parts of this kind, named as the pages' GitHubLinks.parse names them (the shared fixture's form). */
    public Map<String, Object> fields() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("kind", kind);
        out.put("owner", owner);
        switch (kind) {
            case "issue", "pull" -> {
                out.put("repo", repo);
                out.put("number", number);
            }
            case "commit" -> {
                out.put("repo", repo);
                out.put("sha", sha);
            }
            case "blob" -> {
                out.put("repo", repo);
                out.put("ref", ref);
                out.put("path", path);
                out.put("startLine", startLine);
                out.put("endLine", endLine);
                out.put("plain", plain);
            }
            case "pages" -> {
                out.put("repo", repo);
                out.put("path", path);
            }
            case "gist" -> out.put("gistId", gistId);
            default -> out.put("repo", repo);
        }
        out.put("url", url);
        return out;
    }
}
