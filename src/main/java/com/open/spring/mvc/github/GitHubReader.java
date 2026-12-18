package com.open.spring.mvc.github;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.github.GitHubBudget.Priority;

/**
 * The one way OCS reads GitHub, for every feature: GET requests only, to GitHubApi's address alone, with
 * redirects never followed and 10-second timeouts. An address is built only from checked parts (GitHubRepoRef,
 * GitHubPaths, numbers), never from text a person typed. Each request comes out of GitHubBudget, answers are kept
 * in GitHubCache (asked again with their ETag), and an answer bigger than calls.github.max-answer-kb is refused.
 * With a token, a repo is read only after GitHub says it is public (that answer is cached like any other):
 * OCS reads public repos only, even ones the token could read. Without a token GitHub itself answers 404 for a
 * private repo. Every refusal is a GitHubException; BUSY and UNREACHABLE carry the last copy, if any.
 */
@Component
public class GitHubReader {

    private static final Logger logger = LoggerFactory.getLogger(GitHubReader.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    // When GitHub can't be reached, a page waits a minute before asking again.
    private static final int UNREACHABLE_RETRY_SECONDS = 60;
    private static final int MOST_PER_PAGE = 100;
    private static final int MOST_PAGES = 100;
    private static final Set<String> STATES = Set.of("open", "closed", "all");
    private static final Set<String> SORTS = Set.of("created", "updated");

    private final GitHubProperties properties;
    private final GitHubApi api;
    private final GitHubBudget budget;
    private final GitHubCache cache;
    private final Clock clock;
    private final HttpClient http;
    private final AtomicBoolean warnedAboutToken = new AtomicBoolean();

    @Autowired
    public GitHubReader(GitHubProperties properties, GitHubApi api, GitHubBudget budget, GitHubCache cache) {
        this(properties, api, budget, cache, Clock.systemUTC());
    }

    public GitHubReader(GitHubProperties properties, GitHubApi api, GitHubBudget budget, GitHubCache cache, Clock clock) {
        this.properties = properties;
        this.api = api;
        this.budget = budget;
        this.cache = cache;
        this.clock = clock;
        this.http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(TIMEOUT).build();
    }

    /** Whether reads can happen at all: calls.github.enabled and a GitHub address OCS may ask. */
    public boolean on() {
        return properties.isEnabled() && api.usable();
    }

    /** The repo, or REPO_PRIVATE for a private one. */
    public GitHubAnswer<GitHubData.Repo> repo(GitHubRepoRef repo, Priority priority) {
        GitHubAnswer<GitHubData.Repo> answer = get(repo.path(), false, priority, null, GitHubData.Repo::from);
        if (answer.value().isPrivate()) {
            throw new GitHubException(GitHubException.Code.REPO_PRIVATE);
        }
        return answer;
    }

    /** The latest commits (on branch, or the default branch when null), since a time when given, newest first. */
    public GitHubAnswer<List<GitHubData.Commit>> commits(GitHubRepoRef repo, String branch, Instant since, int perPage,
            Priority priority) {
        return commits(repo, branch, since, perPage, 1, priority);
    }

    /** One page of those commits, from 1 (GitHub's page parameter; the first page's address has none). */
    public GitHubAnswer<List<GitHubData.Commit>> commits(GitHubRepoRef repo, String branch, Instant since, int perPage,
            int page, Priority priority) {
        String query = "?per_page=" + perPage(perPage) + (page(page) == 1 ? "" : "&page=" + page(page))
                + (branch == null ? "" : "&sha=" + GitHubPaths.encode(GitHubPaths.ref(branch)))
                + (since == null ? "" : "&since=" + GitHubPaths.encode(since.toString()));
        return inPublicRepo(repo, priority, repo.path() + "/commits" + query, false, GitHubData.Commit::list);
    }

    /** One commit with its line counts and files; kept for immutable-hours when ref is a whole sha. */
    public GitHubAnswer<GitHubData.Commit> commit(GitHubRepoRef repo, String ref, Priority priority) {
        String checked = GitHubPaths.ref(ref);
        return inPublicRepo(repo, priority, repo.path() + "/commits/" + GitHubPaths.encode(checked),
                GitHubPaths.isFullSha(checked), GitHubData.Commit::from);
    }

    /** Pull requests in a state (open, closed, all), sorted by created or updated, newest first. */
    public GitHubAnswer<List<GitHubData.Pull>> pulls(GitHubRepoRef repo, String state, String sort, int perPage,
            Priority priority) {
        String query = "?state=" + allowed(state, STATES) + "&sort=" + allowed(sort, SORTS) + "&direction=desc&per_page="
                + perPage(perPage);
        return inPublicRepo(repo, priority, repo.path() + "/pulls" + query, false, GitHubData.Pull::list);
    }

    /** One pull request with its counts. */
    public GitHubAnswer<GitHubData.Pull> pull(GitHubRepoRef repo, int number, Priority priority) {
        return inPublicRepo(repo, priority, repo.path() + "/pulls/" + number(number), false, GitHubData.Pull::from);
    }

    /** The files a pull request changes, with their patches. */
    public GitHubAnswer<List<GitHubData.ChangedFile>> pullFiles(GitHubRepoRef repo, int number, int perPage, Priority priority) {
        return inPublicRepo(repo, priority, repo.path() + "/pulls/" + number(number) + "/files?per_page=" + perPage(perPage),
                false, GitHubData.ChangedFile::list);
    }

    /** Issues (not pull requests) in a state, updated since a time when given, newest first, with their bodies. */
    public GitHubAnswer<List<GitHubData.Issue>> issues(GitHubRepoRef repo, Instant since, String state, int perPage,
            Priority priority) {
        String query = "?state=" + allowed(state, STATES) + "&sort=updated&direction=desc&per_page=" + perPage(perPage)
                + (since == null ? "" : "&since=" + GitHubPaths.encode(since.toString()));
        return inPublicRepo(repo, priority, repo.path() + "/issues" + query, false, GitHubData.Issue::list);
    }

    /** The check runs on a commit (by sha, branch or tag). */
    public GitHubAnswer<GitHubData.Checks> checkRuns(GitHubRepoRef repo, String ref, Priority priority) {
        String address = repo.path() + "/commits/" + GitHubPaths.encode(GitHubPaths.ref(ref)) + "/check-runs?per_page=" + MOST_PER_PAGE;
        return inPublicRepo(repo, priority, address, false, GitHubData.Checks::from);
    }

    /** The repo's languages, most bytes first. */
    public GitHubAnswer<List<GitHubData.Language>> languages(GitHubRepoRef repo, Priority priority) {
        return inPublicRepo(repo, priority, repo.path() + "/languages", false, GitHubData.Language::list);
    }

    /** Whether the repo has a README GitHub shows. */
    public GitHubAnswer<Boolean> hasReadme(GitHubRepoRef repo, Priority priority) {
        requirePublic(repo, priority);
        try {
            return get(repo.path() + "/readme", false, priority, Boolean.FALSE, node -> Boolean.TRUE);
        } catch (GitHubException e) {
            if (e.getCode() == GitHubException.Code.TOO_LARGE) {
                return new GitHubAnswer<>(Boolean.TRUE, clock.instant(), false);
            }
            throw e;
        }
    }

    /** A file's contents at a ref; kept for immutable-hours when ref is a whole sha. A folder is NOT_FOUND. */
    public GitHubAnswer<GitHubData.File> file(GitHubRepoRef repo, String ref, String path, Priority priority) {
        String checkedRef = GitHubPaths.ref(ref);
        String address = repo.path() + "/contents/" + GitHubPaths.filePath(path) + "?ref=" + GitHubPaths.encode(checkedRef);
        return inPublicRepo(repo, priority, address, GitHubPaths.isFullSha(checkedRef), GitHubData.File::from);
    }

    private <T> GitHubAnswer<T> inPublicRepo(GitHubRepoRef repo, Priority priority, String address, boolean immutable,
            Function<JsonNode, T> parse) {
        requirePublic(repo, priority);
        return get(address, immutable, priority, null, parse);
    }

    // With a token GitHub would answer for a private repo too, so its repo answer is read first; without one,
    // every answer GitHub gives is a public repo's.
    private void requirePublic(GitHubRepoRef repo, Priority priority) {
        if (api.hasToken()) {
            repo(repo, priority);
        }
    }

    private <T> GitHubAnswer<T> get(String address, boolean immutable, Priority priority, T whenMissing,
            Function<JsonNode, T> parse) {
        if (!on()) {
            throw new GitHubException(GitHubException.Code.OFF);
        }
        // A person waiting gets the copy kept for cache-minutes. A background read (a watcher looking for what
        // changed) always asks again with its ETag, so an unchanged answer is a 304; what can't change is kept.
        Optional<GitHubCache.Entry> fresh = cache.fresh(address).filter(entry -> priority == Priority.ASKED || entry.immutable());
        if (fresh.isPresent()) {
            return answer(fresh.get(), true);
        }
        Optional<GitHubCache.Entry> kept = cache.any(address);
        try {
            budget.take(priority);
        } catch (GitHubException busy) {
            throw withCopy(busy, kept);
        }
        HttpResponse<InputStream> response = send(address, kept.map(GitHubCache.Entry::etag).orElse(null), kept);
        int status = response.statusCode();
        byte[] body = status == 304 ? new byte[0] : readCapped(response, kept);
        boolean saysLimit = status == 403 && new String(body, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).contains("rate limit");
        if (budget.record(status, response.headers().map(), saysLimit)) {
            throw withCopy(budget.busy(), kept);
        }
        if (status == 304 && kept.isPresent()) {
            return answer(cache.confirm(address).orElse(kept.get()), false);
        }
        if (status == 200) {
            T value = parse.apply(json(body, kept));
            cache.put(address, response.headers().firstValue("etag").orElse(null), value, immutable, body.length);
            return new GitHubAnswer<>(value, clock.instant(), false);
        }
        if (status == 401) {
            if (warnedAboutToken.compareAndSet(false, true)) {
                logger.warn("GitHub refused the server's token (github.api.token); OCS's GitHub reads fail until it is replaced");
            }
            throw withCopy(new GitHubException(GitHubException.Code.UNREACHABLE, UNREACHABLE_RETRY_SECONDS), kept);
        }
        if (status == 404 && whenMissing != null) {
            cache.put(address, null, whenMissing, immutable, 0);
            return new GitHubAnswer<>(whenMissing, clock.instant(), false);
        }
        if (status >= 300 && status < 500) {
            // Not there (404, 410, 451), moved (a renamed repo's 301, never followed) or refused: GitHub doesn't have it here.
            cache.forget(address);
            throw new GitHubException(GitHubException.Code.NOT_FOUND);
        }
        throw withCopy(new GitHubException(GitHubException.Code.UNREACHABLE, UNREACHABLE_RETRY_SECONDS), kept);
    }

    private HttpResponse<InputStream> send(String address, String etag, Optional<GitHubCache.Entry> kept) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(api.baseUrl() + address))
                .timeout(TIMEOUT)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "OCS-Calls")
                .GET();
        if (api.hasToken()) {
            request.header("Authorization", api.authorization());
        }
        if (etag != null) {
            request.header("If-None-Match", etag);
        }
        try {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            throw withCopy(new GitHubException(GitHubException.Code.UNREACHABLE, UNREACHABLE_RETRY_SECONDS), kept);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw withCopy(new GitHubException(GitHubException.Code.UNREACHABLE, UNREACHABLE_RETRY_SECONDS), kept);
        }
    }

    // Reads at most max-answer-kb, whatever Content-Length says (or doesn't).
    private byte[] readCapped(HttpResponse<InputStream> response, Optional<GitHubCache.Entry> kept) {
        long most = properties.getMaxAnswerKb() * 1024L;
        try (InputStream in = response.body()) {
            long declared = response.headers().firstValueAsLong("content-length").orElse(-1);
            if (declared > most) {
                throw new GitHubException(GitHubException.Code.TOO_LARGE);
            }
            byte[] body = in.readNBytes((int) most + 1);
            if (body.length > most) {
                throw new GitHubException(GitHubException.Code.TOO_LARGE);
            }
            return body;
        } catch (IOException e) {
            throw withCopy(new GitHubException(GitHubException.Code.UNREACHABLE, UNREACHABLE_RETRY_SECONDS), kept);
        }
    }

    private static JsonNode json(byte[] body, Optional<GitHubCache.Entry> kept) {
        try {
            return JSON.readTree(body);
        } catch (IOException e) {
            throw withCopy(new GitHubException(GitHubException.Code.UNREACHABLE, UNREACHABLE_RETRY_SECONDS), kept);
        }
    }

    private static <T> GitHubAnswer<T> answer(GitHubCache.Entry entry, boolean cached) {
        @SuppressWarnings("unchecked")
        T value = (T) entry.value();
        return new GitHubAnswer<>(value, entry.asOf(), cached);
    }

    private static GitHubException withCopy(GitHubException refusal, Optional<GitHubCache.Entry> kept) {
        return kept.map(entry -> refusal.withLastCopy(entry.value(), entry.asOf())).orElse(refusal);
    }

    private static int perPage(int perPage) {
        return Math.max(1, Math.min(MOST_PER_PAGE, perPage));
    }

    // GitHub's pages count from 1; a page past MOST_PAGES is never asked for.
    private static int page(int page) {
        return Math.max(1, Math.min(MOST_PAGES, page));
    }

    private static int number(int number) {
        if (number < 1) {
            throw new GitHubException(GitHubException.Code.LINK_NOT_ALLOWED);
        }
        return number;
    }

    private static String allowed(String value, Set<String> allowed) {
        if (!allowed.contains(value)) {
            throw new GitHubException(GitHubException.Code.LINK_NOT_ALLOWED);
        }
        return value;
    }
}
