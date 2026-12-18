# GitHub in calls and capstone

What OCS reads from GitHub for capstone teams, and the rules every GitHub feature follows: advice receipts, the
team room's repo, code by link and pull request walkthroughs in a call, the brief and the radar for mentors, ship
moments, the demo-ready checklist and the timelapse. Everything Spring asks GitHub goes through one reader in
`mvc/github/`; the routes are in `api/github.http`. Ship moments, the checklist and the timelapse are in
[github-showcase.md](github-showcase.md).

## The rules

- **OCS only reads GitHub.** No route posts, comments, creates or edits anything on GitHub. Where a person should
  write to GitHub (an issue, a review), the page opens github.com with the text filled in, or copies Markdown, and
  the person submits it with their own account.
- **One reader, one budget.** Every request goes through `GitHubReader`: GET only, redirects never followed,
  10-second connect and read timeouts, `Accept: application/vnd.github+json`, `X-GitHub-Api-Version: 2022-11-28`
  and `User-Agent: OCS-Calls`. The browser never asks api.github.com for calls features. (Messages' link cards
  and the kanban board keep their own browser reads.)
- **Only GitHub's API.** `GitHubApi` asks `github.api.base-url` only when it is `https://api.github.com`, or a
  stand-in on this machine for a test setup (`http://127.0.0.1:<port>` or `http://localhost:<port>`). Any other
  address (a GitHub Enterprise server, say) turns OCS's GitHub reads off while AI grading goes on using it.
- **Addresses come from checked parts.** A repo is `owner/name` as GitHub allows them (`GitHubRepoRef`), numbers
  are numbers, a ref is `[A-Za-z0-9._/-]{1,200}` without `..` or `//`, and a file path is encoded one name at a
  time (`GitHubPaths`). A link a person gives is read by `GitHubLinkRules`, which reads links exactly as Pages'
  `GitHubLinks` does (one fixture, `src/test/resources/github/github-links.json`, byte-identical with Pages'
  `tests/fixtures/github-links.json`); anything else is `GITHUB_LINK_NOT_ALLOWED`.
- **Public repos only.** With the school's token the reader first reads the repo (cached like any answer) and
  refuses a private one with `GITHUB_REPO_PRIVATE`, even though the token could read it. Without a token GitHub
  itself answers a private repo as missing (`GITHUB_NOT_FOUND`).
- **Answers are capped.** An answer bigger than `calls.github.max-answer-kb` is refused (`GITHUB_TOO_LARGE`),
  whatever its `Content-Length` says.
- **Nothing is stored.** Answers live in Spring's memory (`GitHubCache`) and a restart forgets them.

## What is read

`GitHubReader` returns typed answers (`GitHubData`) with when GitHub sent them (`asOf`) and whether they are the
kept copy (`cached`):

| Read | GitHub's route | Kept |
|---|---|---|
| a repo (public check, default branch, description, homepage, Pages, last push) | `/repos/{o}/{r}` | cache-minutes |
| the latest commits, on a branch, since a time | `/repos/{o}/{r}/commits` | cache-minutes |
| one commit with its line counts and files | `/repos/{o}/{r}/commits/{ref}` | immutable-hours at a whole sha |
| pull requests, one pull request, its files with patches | `/repos/{o}/{r}/pulls`, `/pulls/{n}`, `/pulls/{n}/files` | cache-minutes |
| issues (not pull requests) since a time | `/repos/{o}/{r}/issues` | cache-minutes |
| check runs on a ref (failing, pending, passing) | `/repos/{o}/{r}/commits/{ref}/check-runs` | cache-minutes |
| languages, most bytes first | `/repos/{o}/{r}/languages` | cache-minutes |
| whether there is a README | `/repos/{o}/{r}/readme` | cache-minutes |
| a file's contents at a ref (text, or binary with no text) | `/repos/{o}/{r}/contents/{path}?ref=` | immutable-hours at a whole sha |

A copy older than `calls.github.cache-minutes` is asked for again with its `ETag`; GitHub's 304 confirms it
without sending it again. A background read (a watcher looking for what changed) never takes a kept copy that can
change: it always asks with the `ETag`, so an unchanged answer is a 304. A commit or file at a whole sha can't
change, so it is kept `calls.github.immutable-hours`. At most `calls.github.cache-entries` answers are kept (the
least recently used go first), and never more than 64 MB.

## The budget and its priorities

`GitHubBudget` reads `X-RateLimit-Remaining` and `X-RateLimit-Reset` from every answer and honours a `Retry-After`
from GitHub's secondary limits. Without the school's token GitHub allows the server's address 60 requests an hour,
so the server also keeps its own count: at most `calls.github.per-hour-without-token` in any hour, for every
feature together (advice receipts included).

Every read has a priority:

- **ASKED**, a person is waiting (a refresh, a link opened, the team room's Repo tab): it stops when GitHub says
  `calls.github.floor` requests are left.
- **BACKGROUND**, nobody is waiting (ship moments, the radar's refresh, the timelapse): it stops at
  `calls.github.background-floor` left, so people asking always come first and AI grading's use of the token
  keeps room. Without a token background reads never run, unless `calls.github.background-without-token=true`.

When a read is stopped, or GitHub answers 403 or 429 for a limit, it is `GITHUB_BUSY`: 503 with `Retry-After`
(GitHub's reset time minus now, at least 30 seconds). Nothing more is asked until then.

## Answers and refusals

`GitHubExceptionHandler` answers a `GitHubException` from any controller with its status and
`{"reason": "GITHUB_<CODE>"}`. When the reader had a copy of what was asked, the answer carries it as `copy`,
with `stale: true` and `asOf`, so a page can keep showing it and say how old it is.

| Reason | Status | When |
|---|---|---|
| `GITHUB_NO_REPO` | 404 | the team hasn't saved its repo (the team room's Repo tab) |
| `GITHUB_REPO_PRIVATE` | 403 | the repo is private |
| `GITHUB_NOT_FOUND` | 404 | GitHub has no such repo, file, pull request or ref (a renamed repo's redirect isn't followed) |
| `GITHUB_BUSY` | 503 + `Retry-After` | the hour's requests are used up |
| `GITHUB_UNREACHABLE` | 503 + `Retry-After: 60` | GitHub didn't answer, answered with an error, or refused the token |
| `GITHUB_LINK_NOT_ALLOWED` | 400 | a link isn't one OCS opens |
| `GITHUB_TOO_LARGE` | 502 | GitHub's answer is bigger than `calls.github.max-answer-kb` |
| `GITHUB_OFF` | 404 | `calls.github.enabled` is false |

Pages has one sentence for each in `_projects/systems/calls/data/reasons/`, and `CallGitHub.get` turns a reason
into it (with the time from `Retry-After` and the copy's `asOf`).

## The team's repo

A team saves its repo once, for advice receipts (`PUT /api/advice/repo`, the team room's Repo tab).
`GitHubTeamRepos.forGroup` reads it for every other feature, and `requireReader` lets in the team's students, its
approved mentors and staff.

`GET /api/github/repo/{groupId}` answers `{groupId, repo, public, defaultBranch, description, homepage, hasPages,
languages, pushedAt, asOf, stale}`: `languages` is the top 3 by bytes (left empty when only that read fails), and
`homepage` is dropped unless it is an `http(s)://` address. Refusals: 401, 403 `NOT_ON_THE_TEAM`, 404
`GROUP_NOT_FOUND`, then the GitHub reasons above. While calls are off every answer is 404 `calls_disabled`.

## The token

The reader uses the server's existing `github.api.token` (`GITHUB_API_TOKEN`, already used by AI grading) when it
is set, and no token otherwise. It is never a student's or mentor's token, not even the gist token. It goes only
in the `Authorization` header: never in a log line, an error or an answer (`GitHubApi.toString()` says only
whether one is set). A token GitHub refuses is logged once, without the token, and reads answer
`GITHUB_UNREACHABLE` until it is replaced.

Call pages learn two switches from `GET /api/calls/settings` (`GitHubFeatureSetting`): `github` (reads may happen)
and `githubLive` (background reads may run too: the token is set, or `calls.github.background-without-token`).
That is all a page learns about the token.

Optional: `GITHUB_API_TOKEN` raises the limit from 50 to 5,000 requests an hour and turns on live ship moments.
A fine-grained token with no repository permissions (public repositories, read-only) is enough.

## Turning it off

`calls.github.enabled=false` turns every GitHub feature off: the reader asks nothing (`GITHUB_OFF`), `github` and
`githubLive` are false so pages hide their GitHub parts, and an advice refresh answers 404 `GITHUB_OFF` (the
receipts already linked stay readable).

## Settings

`calls.*` keys that don't bind to `CallsProperties`, so they stay out of `application.properties` (they bind to
`GitHubProperties`); set one as an environment override only to change it. The brief and the review radar add four
of their own (`GitHubBriefProperties`), listed in [github-loop.md](github-loop.md).

| Property | Default | What it does |
|---|---|---|
| `calls.github.enabled` | `true` | one switch for every GitHub feature |
| `calls.github.cache-minutes` | `10` | how long an answer is used before GitHub is asked again (with its ETag) |
| `calls.github.immutable-hours` | `24` | how long a commit or file at a whole sha is kept |
| `calls.github.cache-entries` | `2000` | the most answers kept; the least recently used go first |
| `calls.github.max-answer-kb` | `1024` | the biggest answer read; a bigger one is `GITHUB_TOO_LARGE` |
| `calls.github.per-hour-without-token` | `50` | requests the whole server makes in any hour without a token (GitHub allows 60) |
| `calls.github.floor` | `5` | requests GitHub must have left for a person's read |
| `calls.github.background-floor` | `300` | requests GitHub must have left for a background read |
| `calls.github.background-without-token` | `false` | lets background reads run without a token (they share the 50) |
| `github.api.base-url` | `https://api.github.com` (`GITHUB_API_BASE_URL`) | GitHub's API, or a stand-in on this machine for a test setup |
| `github.api.token` | blank (`GITHUB_API_TOKEN`) | the school's token, shared with AI grading |

## Tests

`./mvnw test -Dtest='com/open/spring/mvc/github/*Test,com/open/spring/mvc/capstone/advice/*Test'`. The reader
tests run against `GitHubStub`, a stand-in GitHub on this machine, and check the token never reaches a log line
(a log capture). The test setup's fake GitHub (`~/ocs-test-calls/helpers/fake-github/`, port 9557) answers every
read above with ETags, counting `X-RateLimit-*` headers and fixture repos (`ocs-demo/comm-and-cap`, `ocs-demo/nova`,
`ocs-demo/secret`).
