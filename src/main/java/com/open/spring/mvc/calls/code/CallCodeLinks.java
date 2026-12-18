package com.open.spring.mvc.calls.code;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.github.GitHubBudget;
import com.open.spring.mvc.github.GitHubData;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubLink;
import com.open.spring.mvc.github.GitHubLinkRules;
import com.open.spring.mvc.github.GitHubPaths;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubRepoRef;
import com.open.spring.mvc.person.Person;

/**
 * Code by link: a GitHub file link (github.com/o/r/blob/ref/path#L10-L40) read for a call. The ref is pinned to its
 * commit's sha first, so everyone reads the same version even if the team pushes while they talk; the answer is a
 * window of at most calls.github.file-window-lines around the chosen lines, as text. Nothing runs it.
 */
@Service
public class CallCodeLinks {

    /** A file's lines for the call's code view, with the permalink at the pinned sha. */
    public record CodeFile(String repo, String ref, String sha, String path, Integer startLine, Integer endLine,
            int firstLine, List<String> lines, int totalLines, String language, String permalink) {
    }

    private static final Map<String, String> LANGUAGES = Map.of("java", "java", "py", "python", "js", "javascript",
            "mjs", "javascript", "cjs", "javascript");

    private final CallGitHubShares shares;
    private final GitHubReader reader;
    private final CallGitHubShareSettings settings;

    public CallCodeLinks(CallGitHubShares shares, GitHubReader reader, CallGitHubShareSettings settings) {
        this.shares = shares;
        this.reader = reader;
        this.settings = settings;
    }

    /**
     * The file at the link, for someone in the call: 400 GITHUB_LINK_NOT_ALLOWED for anything but a file link,
     * 422 GITHUB_FILE_TOO_BIG or GITHUB_FILE_BINARY, and github-kit's refusals (private, not found, busy).
     */
    public CodeFile read(Person person, long callId, String url) {
        shares.admit(person, callId);
        GitHubLink link = GitHubLinkRules.require(url, "blob");
        GitHubRepoRef repo = link.repoRef();
        String sha = GitHubPaths.isFullSha(link.ref()) ? link.ref()
                : reader.commit(repo, link.ref(), GitHubBudget.Priority.ASKED).value().sha();
        GitHubData.File file;
        try {
            file = reader.file(repo, sha, link.path(), GitHubBudget.Priority.ASKED).value();
        } catch (GitHubException e) {
            if (e.getCode() == GitHubException.Code.TOO_LARGE) {
                throw new CallException(HttpStatus.UNPROCESSABLE_ENTITY, "GITHUB_FILE_TOO_BIG");
            }
            throw e;
        }
        if (file.size() > settings.getFileMaxKb() * 1024L) {
            throw new CallException(HttpStatus.UNPROCESSABLE_ENTITY, "GITHUB_FILE_TOO_BIG");
        }
        if (file.binary() || file.text() == null) {
            throw new CallException(HttpStatus.UNPROCESSABLE_ENTITY, "GITHUB_FILE_BINARY");
        }
        return window(repo, link, sha, file.text());
    }

    private CodeFile window(GitHubRepoRef repo, GitHubLink link, String sha, String text) {
        String[] all = text.split("\n", -1);
        int total = text.endsWith("\n") ? all.length - 1 : all.length;
        total = Math.max(1, total);
        Integer start = link.startLine() == null ? null : Math.min(Math.max(1, link.startLine()), total);
        Integer end = start == null ? null : Math.min(Math.max(start, link.endLine() == null ? start : link.endLine()), total);
        int size = Math.max(1, settings.getFileWindowLines());
        int from = 1;
        if (start != null) {
            int chosen = end - start + 1;
            from = chosen >= size ? start : Math.max(1, start - (size - chosen) / 2);
        }
        int to = Math.min(total, from + size - 1);
        from = Math.max(1, Math.min(from, to - size + 1));
        List<String> lines = Arrays.asList(all).subList(from - 1, to);
        String permalink = "https://github.com/" + repo.owner() + "/" + repo.name() + "/blob/" + sha + "/" + link.path()
                + (start == null ? "" : "#L" + start + (end > start ? "-L" + end : ""));
        return new CodeFile(repo.owner() + "/" + repo.name(), link.ref(), sha, link.path(), start, end, from, List.copyOf(lines),
                total, languageOf(link.path()), permalink);
    }

    /** One of the code view's languages (java, python, javascript), from the file's extension, or text. */
    static String languageOf(String path) {
        int dot = path.lastIndexOf('.');
        String extension = dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
        return LANGUAGES.getOrDefault(extension, "text");
    }
}
