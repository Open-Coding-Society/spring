package com.open.spring.mvc.github;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A repo as owner/name, checked as GitHub allows them: the only form a repo takes on its way into a
 * request's address. GitHub ignores case in both, so key() is the lower-case form for caches.
 */
public record GitHubRepoRef(String owner, String name) {

    private static final Pattern OWNER = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    public GitHubRepoRef {
        if (!isOwner(owner) || !isName(name)) {
            throw new GitHubException(GitHubException.Code.LINK_NOT_ALLOWED);
        }
    }

    /** "owner/name", or LINK_NOT_ALLOWED for anything else. */
    public static GitHubRepoRef parse(String repo) {
        if (!isRepo(repo)) {
            throw new GitHubException(GitHubException.Code.LINK_NOT_ALLOWED);
        }
        int slash = repo.indexOf('/');
        return new GitHubRepoRef(repo.substring(0, slash), repo.substring(slash + 1));
    }

    /** Whether this is an owner/name GitHub could have (advice's Repo setting is saved only when it is). */
    public static boolean isRepo(String repo) {
        if (repo == null) {
            return false;
        }
        int slash = repo.indexOf('/');
        return slash > 0 && isOwner(repo.substring(0, slash)) && isName(repo.substring(slash + 1));
    }

    static boolean isOwner(String owner) {
        return owner != null && OWNER.matcher(owner).matches();
    }

    static boolean isName(String name) {
        return name != null && NAME.matcher(name).matches() && !name.equals(".") && !name.contains("..");
    }

    /** The repo's address under GitHub's API: /repos/owner/name. */
    public String path() {
        return "/repos/" + owner + "/" + name;
    }

    /** owner/name in lower case: the same repo however it was typed. */
    public String key() {
        return (owner + "/" + name).toLowerCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return owner + "/" + name;
    }
}
