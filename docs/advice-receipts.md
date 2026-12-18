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
| `POST /api/advice/refresh {groupId}` | the team's students, its mentors, staff | 409 `NO_REPO`, 503 `GITHUB_LIMIT` or `GITHUB_UNREACHABLE` with `Retry-After`, 404 `REPO_NOT_FOUND`, 404 `GITHUB_OFF` |
| `POST /api/advice/{id}/receipt {url}` | the team's students, staff | 400 `BAD_COMMIT_URL` (only `https://github.com/<owner>/<name>/commit/<sha>`), 400 `NOT_TEAM_REPO`, 403 `NOT_A_STUDENT` |

## Staying inside GitHub's limit

Commits are read through the server's one GitHub reader ([github.md](github.md)), so advice shares its rules,
its memory copy and its hourly budget with every other GitHub feature.

- `GitHubCommitsClient` asks `GitHubReader` for the repo's latest `calls.advice.max-commits` commits, as a person
  waiting. The reader asks only GitHub's API (`github.api.base-url`), never follows a redirect, checks the repo
  against the strict pattern before building the address, and sends the server's `github.api.token`
  (`GITHUB_API_TOKEN`) only when one is set.
- A refresh within `calls.github.cache-minutes` is answered from the reader's copy (`cached: true`) and spends
  nothing; after that GitHub is asked again with the copy's ETag.
- Without a token the whole server makes at most `calls.github.per-hour-without-token` requests in any hour, for
  every GitHub feature together. When that or GitHub's own limit is used up, a refresh is 503 `GITHUB_LIMIT` with
  `Retry-After`, without asking GitHub. A GitHub that can't be reached is 503 `GITHUB_UNREACHABLE` with
  `Retry-After: 60`. A private or missing repo is 404 `REPO_NOT_FOUND`, and with `calls.github.enabled=false` a
  refresh is 404 `GITHUB_OFF`. Receipts already linked stay.

## Settings

`calls.advice.max-commits` binds to `AdviceProperties`, not `CallsProperties`, so it stays out of
`application.properties`; set it as an environment override only to change it. How GitHub is read (the
`calls.github.*` settings, `GITHUB_API_TOKEN` and `GITHUB_API_BASE_URL`) is set once for every GitHub feature, in
[github.md](github.md).

| Property | Default | What it does |
|---|---|---|
| `calls.advice.max-commits` | `50` | the latest commits one refresh reads (at most 100) |
