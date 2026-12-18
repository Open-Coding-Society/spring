package com.open.spring.mvc.calls.code;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.open.spring.mvc.github.GitHubBudget;
import com.open.spring.mvc.github.GitHubData;
import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubLink;
import com.open.spring.mvc.github.GitHubLinkRules;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubRepoRef;
import com.open.spring.mvc.person.Person;

/**
 * A pull request for a walkthrough: its title and state, its checks, and at most calls.github.pr-max-files files
 * with their patches, each cut at calls.github.patch-max-kb. The author's login is never sent: the people in the
 * call know whose pull request it is, and a TV never shows a login.
 */
@Service
public class CallPullReads {

    public record PullFile(String path, String status, int additions, int deletions, String patch, boolean truncated,
            String previousPath) {
    }

    public record Checks(String state, List<String> failing) {
    }

    public record PullView(String url, String repo, int number, String title, String state, boolean draft, boolean merged,
            String base, String head, String headSha, Checks checks, List<PullFile> files, int moreFiles,
            String permalinkBase) {
    }

    private final CallGitHubShares shares;
    private final GitHubReader reader;
    private final CallGitHubShareSettings settings;

    public CallPullReads(CallGitHubShares shares, GitHubReader reader, CallGitHubShareSettings settings) {
        this.shares = shares;
        this.reader = reader;
        this.settings = settings;
    }

    /** The pull request at the link, for someone in the call (their per-minute share applies). */
    public PullView read(Person person, long callId, String url) {
        shares.admit(person, callId);
        return read(GitHubLinkRules.require(url, "pull"));
    }

    PullView read(GitHubLink link) {
        GitHubRepoRef repo = link.repoRef();
        GitHubData.Pull pull = reader.pull(repo, link.number(), GitHubBudget.Priority.ASKED).value();
        int most = Math.max(1, Math.min(100, settings.getPrMaxFiles()));
        List<GitHubData.ChangedFile> changed = reader.pullFiles(repo, link.number(), most, GitHubBudget.Priority.ASKED).value();
        List<PullFile> files = new ArrayList<>();
        for (GitHubData.ChangedFile file : changed.subList(0, Math.min(most, changed.size()))) {
            files.add(fileOf(file));
        }
        int listed = pull.changedFiles() == null ? changed.size() : pull.changedFiles();
        String slug = repo.owner() + "/" + repo.name();
        return new PullView(link.url(), slug, pull.number(), pull.title(), pull.state(), pull.draft(), pull.merged(),
                pull.baseRef(), pull.headRef(), pull.headSha(), checksOf(repo, pull.headSha()), List.copyOf(files),
                Math.max(0, listed - files.size()),
                pull.headSha() == null ? null : "https://github.com/" + slug + "/blob/" + pull.headSha());
    }

    // Checks are a chip beside the title: a GitHub hiccup there doesn't stop the walkthrough.
    private Checks checksOf(GitHubRepoRef repo, String sha) {
        if (sha == null) {
            return new Checks("none", List.of());
        }
        try {
            GitHubData.Checks checks = reader.checkRuns(repo, sha, GitHubBudget.Priority.ASKED).value();
            return new Checks(checks.state(), checks.failing());
        } catch (GitHubException e) {
            return new Checks("unknown", List.of());
        }
    }

    private PullFile fileOf(GitHubData.ChangedFile file) {
        String patch = file.patch() == null ? "" : file.patch();
        int limit = Math.max(1, settings.getPatchMaxKb()) * 1024;
        boolean truncated = file.patch() == null && file.additions() + file.deletions() > 0;
        byte[] bytes = patch.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > limit) {
            String cut = new String(bytes, 0, limit, StandardCharsets.UTF_8);
            int lastLine = cut.lastIndexOf('\n');
            patch = lastLine > 0 ? cut.substring(0, lastLine) : "";
            truncated = true;
        }
        return new PullFile(file.path(), file.status(), file.additions(), file.deletions(), patch, truncated, file.previousPath());
    }
}
