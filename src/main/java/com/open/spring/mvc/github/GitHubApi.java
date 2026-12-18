package com.open.spring.mvc.github;

import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Where GitHub's API is and the school's token, if any: github.api.base-url and github.api.token, the same
 * values AI grading reads. OCS asks only https://api.github.com, or a stand-in on this machine for a test setup
 * (http://127.0.0.1:port or http://localhost:port); with any other base URL (a GitHub Enterprise server, say)
 * OCS's GitHub reads are off while AI grading goes on using it. The token is sent only in the Authorization
 * header: toString(), logs and answers say only whether one is set.
 */
@Component
public class GitHubApi {

    private static final Logger logger = LoggerFactory.getLogger(GitHubApi.class);
    private static final Pattern ALLOWED = Pattern.compile("https://api\\.github\\.com/?|http://(127\\.0\\.0\\.1|localhost):[0-9]{2,5}/?");

    private final String baseUrl;
    private final String token;

    @Autowired
    public GitHubApi(@Value("${github.api.base-url:https://api.github.com}") String baseUrl,
            @Value("${github.api.token:}") String token) {
        String base = baseUrl == null ? "" : baseUrl.strip();
        this.baseUrl = ALLOWED.matcher(base).matches() ? stripSlash(base) : null;
        this.token = token == null ? "" : token.strip();
        if (this.baseUrl == null) {
            logger.warn("github.api.base-url is not https://api.github.com or a stand-in on this machine, so OCS's"
                    + " GitHub reads are off (AI grading still uses it)");
        }
    }

    private static String stripSlash(String base) {
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    /** Whether OCS may ask this API at all. */
    public boolean usable() {
        return baseUrl != null;
    }

    /** Whether the school set a token (5,000 requests an hour instead of 60). */
    public boolean hasToken() {
        return !token.isEmpty();
    }

    /** The API's address without a trailing slash; null when unusable. */
    String baseUrl() {
        return baseUrl;
    }

    /** The Authorization header's value, for GitHubReader alone. */
    String authorization() {
        return "Bearer " + token;
    }

    @Override
    public String toString() {
        return "GitHubApi[" + (baseUrl == null ? "not usable" : baseUrl) + ", token " + (hasToken() ? "set" : "not set") + "]";
    }
}
