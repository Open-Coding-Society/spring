# Advice receipts

A mentor's advice to a capstone team, and the team's commits that answer it. A mentor who opted in logs advice;
the team names its public repo; commits whose message cites `advice #<id>` become that advice's receipts, read
from GitHub's public API, and a team student can link a commit by hand. Everything is in
`mvc/capstone/advice/`; the routes are in `api/mentor-tools.http`.

## Tables

`AdviceTableInitializer` creates, when calls are on: `capstone_advice` (the advice), `capstone_advice_receipt`
(one commit per advice once: unique advice and sha), `capstone_advice_repo` (each team's `owner/name`) and
`capstone_advice_opt_in` (each mentor's choice).

## Routes

| Route | Who | Refusals |
|---|---|---|
| `GET /api/advice?groupId=` | the team's students, its mentors, staff | 403 `NOT_ON_THE_TEAM`, 404 `GROUP_NOT_FOUND` |
| `PUT /api/advice/me/opt-in {optIn}` | mentors | 403 `NOT_A_MENTOR` |
| `POST /api/advice {groupId, text}` | an opted-in mentor of that team | 409 `NOT_OPTED_IN`, 403 `NOT_YOUR_TEAM`, 400 `BAD_TEXT` (1 to 300 characters) |
| `PUT /api/advice/repo {groupId, repo}` | the team's students, staff | 400 `BAD_REPO` (strict `owner/name`) |
| `POST /api/advice/refresh {groupId}` | the team's students, its mentors, staff | 409 `NO_REPO`, 503 `GITHUB_LIMIT` or `GITHUB_UNREACHABLE` with `Retry-After`, 404 `REPO_NOT_FOUND` |
| `POST /api/advice/{id}/receipt {url}` | the team's students, staff | 400 `BAD_COMMIT_URL` (only `https://github.com/<owner>/<name>/commit/<sha>`), 400 `NOT_TEAM_REPO`, 403 `NOT_A_STUDENT` |

## Staying inside GitHub's limit

Without a token GitHub allows the whole server 60 requests an hour.

- `GitHubCommitsClient` asks only `https://api.github.com/repos/<owner>/<name>/commits`, never follows a
  redirect, and checks the repo against the strict pattern again before building the URL.
- `AdviceGitHubBudget` keeps each repo's commits for `calls.advice.cache-minutes`; a refresh inside that window
  is answered from the cache (`cached: true`) and spends nothing.
- The server makes at most `calls.advice.github-per-hour` uncached requests in any hour. The next refresh is
  answered 503 `GITHUB_LIMIT` with `Retry-After` set to the seconds until one is free, without asking GitHub.
- GitHub's own limit (403 with no requests left, or 429) is answered the same way with GitHub's wait. A GitHub
  that can't be reached is 503 `GITHUB_UNREACHABLE` with `Retry-After: 60`. Receipts already linked stay.

## Settings

`calls.*` keys that do not bind to `CallsProperties`, so they stay out of `application.properties`; set them
as environment overrides.

| Property | Default | What it does |
|---|---|---|
| `calls.advice.github-token` | blank (held) | a token would need a GitHub account for the server; sent only when set, never logged |
| `calls.advice.github-per-hour` | `50` | uncached GitHub requests the server may make in any hour |
| `calls.advice.cache-minutes` | `10` | how long a repo's commits are kept |
| `calls.advice.max-commits` | `50` | the latest commits one refresh reads (at most 100) |
| `calls.advice.github-api` | `https://api.github.com` | where commits are read; a test setup may name a stub on this machine (`http://127.0.0.1:<port>`), and any other value stops Spring at startup |
