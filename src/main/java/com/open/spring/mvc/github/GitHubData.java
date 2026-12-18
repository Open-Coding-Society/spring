package com.open.spring.mvc.github;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * GitHub's answers as GitHubReader returns them: only the parts OCS uses, read from GitHub's REST shapes. A
 * person's GitHub login appears only where a feature needs it (a commit's or pull request's author, a review
 * request); what a page shows of it is the feature's choice.
 */
public final class GitHubData {

    private static final Set<String> FAILED = Set.of("failure", "timed_out", "cancelled", "action_required", "startup_failure");

    private GitHubData() {
    }

    /** GET /repos/{owner}/{repo}. */
    public record Repo(String fullName, boolean isPrivate, String defaultBranch, String description, String homepage,
            boolean hasPages, Instant pushedAt, String url) {
        static Repo from(JsonNode node) {
            return new Repo(field(node, "full_name"), node.path("private").asBoolean(true), field(node, "default_branch"),
                    field(node, "description"), field(node, "homepage"), node.path("has_pages").asBoolean(false),
                    time(node, "pushed_at"), field(node, "html_url"));
        }
    }

    /**
     * A commit. In a list (GET /commits) additions, deletions and files are null; one commit
     * (GET /commits/{ref}) has them. author is the GitHub login, null for a commit made without an account.
     */
    public record Commit(String sha, String message, String author, Instant committedAt, String url, Integer additions,
            Integer deletions, List<ChangedFile> files) {
        static Commit from(JsonNode node) {
            JsonNode commit = node.path("commit");
            Instant at = time(commit.path("author"), "date");
            JsonNode stats = node.path("stats");
            return new Commit(field(node, "sha"), field(commit, "message"), login(node.path("author")),
                    at == null ? time(commit.path("committer"), "date") : at, field(node, "html_url"),
                    stats.isObject() ? stats.path("additions").asInt() : null,
                    stats.isObject() ? stats.path("deletions").asInt() : null,
                    node.path("files").isArray() ? ChangedFile.list(node.path("files")) : null);
        }

        static List<Commit> list(JsonNode node) {
            return each(node, Commit::from);
        }
    }

    /** A file a commit or pull request changed; patch is null when GitHub sends none (a big or binary file). */
    public record ChangedFile(String path, String status, int additions, int deletions, String patch, String previousPath) {
        static ChangedFile from(JsonNode node) {
            return new ChangedFile(field(node, "filename"), field(node, "status"), node.path("additions").asInt(),
                    node.path("deletions").asInt(), field(node, "patch"), field(node, "previous_filename"));
        }

        static List<ChangedFile> list(JsonNode node) {
            return each(node, ChangedFile::from);
        }
    }

    /**
     * A pull request. In a list (GET /pulls) additions, deletions, changedFiles and commits are null; one pull
     * request (GET /pulls/{n}) has them. merged is read from merged_at, which both send. labels are the names of its
     * labels (a team asks its mentor for a review with calls.github.review-label).
     */
    public record Pull(int number, String title, String state, boolean draft, boolean merged, String author,
            Instant createdAt, Instant updatedAt, Instant closedAt, Instant mergedAt, String headSha, String headRef,
            String baseRef, String url, List<String> requestedReviewers, Integer additions, Integer deletions,
            Integer changedFiles, Integer commits, List<String> labels) {
        /** A pull request without its labels, as code written before they were read makes one: it has none. */
        public Pull(int number, String title, String state, boolean draft, boolean merged, String author,
                Instant createdAt, Instant updatedAt, Instant closedAt, Instant mergedAt, String headSha, String headRef,
                String baseRef, String url, List<String> requestedReviewers, Integer additions, Integer deletions,
                Integer changedFiles, Integer commits) {
            this(number, title, state, draft, merged, author, createdAt, updatedAt, closedAt, mergedAt, headSha, headRef,
                    baseRef, url, requestedReviewers, additions, deletions, changedFiles, commits, List.of());
        }

        static Pull from(JsonNode node) {
            Instant mergedAt = time(node, "merged_at");
            boolean single = node.has("changed_files");
            return new Pull(node.path("number").asInt(), field(node, "title"), field(node, "state"),
                    node.path("draft").asBoolean(false), mergedAt != null || node.path("merged").asBoolean(false),
                    login(node.path("user")), time(node, "created_at"), time(node, "updated_at"), time(node, "closed_at"),
                    mergedAt, field(node.path("head"), "sha"), field(node.path("head"), "ref"), field(node.path("base"), "ref"),
                    field(node, "html_url"), logins(node.path("requested_reviewers")),
                    single ? node.path("additions").asInt() : null, single ? node.path("deletions").asInt() : null,
                    single ? node.path("changed_files").asInt() : null, single ? node.path("commits").asInt() : null,
                    names(node.path("labels")));
        }

        static List<Pull> list(JsonNode node) {
            return each(node, Pull::from);
        }
    }

    /** An issue (GET /issues lists pull requests too; those are left out). body is "" when it has none. */
    public record Issue(int number, String title, String state, String body, String author, Instant createdAt,
            Instant updatedAt, Instant closedAt, String url) {
        static Issue from(JsonNode node) {
            String body = field(node, "body");
            return new Issue(node.path("number").asInt(), field(node, "title"), field(node, "state"), body == null ? "" : body,
                    login(node.path("user")), time(node, "created_at"), time(node, "updated_at"), time(node, "closed_at"),
                    field(node, "html_url"));
        }

        static List<Issue> list(JsonNode node) {
            List<Issue> issues = new ArrayList<>();
            for (JsonNode item : node) {
                if (!item.has("pull_request")) {
                    issues.add(from(item));
                }
            }
            return List.copyOf(issues);
        }
    }

    /** One check run on a commit. conclusion is null while it runs. */
    public record CheckRun(String name, String status, String conclusion, String url) {
        static CheckRun from(JsonNode node) {
            return new CheckRun(field(node, "name"), field(node, "status"), field(node, "conclusion"), field(node, "html_url"));
        }
    }

    /** A commit's check runs (GET /commits/{ref}/check-runs). */
    public record Checks(int total, List<CheckRun> runs) {
        static Checks from(JsonNode node) {
            return new Checks(node.path("total_count").asInt(), each(node.path("check_runs"), CheckRun::from));
        }

        /** "failing" if any run failed, else "pending" while any runs, "passing" when all are done, "none" without runs. */
        public String state() {
            if (runs.isEmpty()) {
                return "none";
            }
            if (!failing().isEmpty()) {
                return "failing";
            }
            return runs.stream().allMatch(run -> "completed".equals(run.status())) ? "passing" : "pending";
        }

        /** The names of the runs that failed. */
        public List<String> failing() {
            return runs.stream().filter(run -> run.conclusion() != null && FAILED.contains(run.conclusion()))
                    .map(CheckRun::name).toList();
        }
    }

    /** One language of a repo and how many bytes of it GitHub counted. */
    public record Language(String name, long bytes) {
        static List<Language> list(JsonNode node) {
            List<Language> languages = new ArrayList<>();
            for (Iterator<Map.Entry<String, JsonNode>> fields = node.fields(); fields.hasNext();) {
                Map.Entry<String, JsonNode> field = fields.next();
                languages.add(new Language(field.getKey(), field.getValue().asLong()));
            }
            languages.sort(Comparator.comparingLong(Language::bytes).reversed());
            return List.copyOf(languages);
        }
    }

    /**
     * A file's contents at a ref (GET /contents/{path}?ref=). text is null for a binary file (one with a NUL
     * byte, or bytes that aren't UTF-8).
     */
    public record File(String path, String blobSha, long size, String text, boolean binary) {
        static File from(JsonNode node) {
            if (!node.isObject() || !"file".equals(field(node, "type"))) {
                throw new GitHubException(GitHubException.Code.NOT_FOUND);
            }
            if (!"base64".equals(field(node, "encoding"))) {
                throw new GitHubException(GitHubException.Code.TOO_LARGE);
            }
            byte[] bytes;
            try {
                bytes = Base64.getMimeDecoder().decode(node.path("content").asText(""));
            } catch (IllegalArgumentException e) {
                throw new GitHubException(GitHubException.Code.UNREACHABLE);
            }
            String text = textOf(bytes);
            return new File(field(node, "path"), field(node, "sha"), node.path("size").asLong(bytes.length), text, text == null);
        }

        private static String textOf(byte[] bytes) {
            for (byte b : bytes) {
                if (b == 0) {
                    return null;
                }
            }
            try {
                return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            } catch (CharacterCodingException e) {
                return null;
            }
        }
    }

    private interface Reader<T> {
        T read(JsonNode node);
    }

    private static <T> List<T> each(JsonNode node, Reader<T> reader) {
        List<T> out = new ArrayList<>();
        if (node.isArray()) {
            for (JsonNode item : node) {
                out.add(reader.read(item));
            }
        }
        return List.copyOf(out);
    }

    private static String field(JsonNode node, String name) {
        JsonNode value = node.path(name);
        return value.isTextual() ? value.asText() : null;
    }

    private static String login(JsonNode user) {
        return user.isObject() ? field(user, "login") : null;
    }

    private static List<String> logins(JsonNode users) {
        List<String> out = new ArrayList<>();
        if (users.isArray()) {
            for (JsonNode user : users) {
                String login = login(user);
                if (login != null) {
                    out.add(login);
                }
            }
        }
        return List.copyOf(out);
    }

    private static List<String> names(JsonNode labels) {
        List<String> out = new ArrayList<>();
        if (labels.isArray()) {
            for (JsonNode label : labels) {
                String name = label.isObject() ? field(label, "name") : null;
                if (name != null) {
                    out.add(name);
                }
            }
        }
        return List.copyOf(out);
    }

    private static Instant time(JsonNode node, String name) {
        String value = field(node, name);
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
