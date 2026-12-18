# The GitHub loop: the brief and the review radar

What Spring gives the capstone pages so a mentor call starts from the team's work and ends in it: the brief (what a
team did on GitHub since its last call) and the radar (the pull requests waiting for a mentor). Both read GitHub only
through the kit's reader, so docs/github.md's rules hold here too: read only, public repos only, one budget, nothing
stored. The routes are in `api/github-loop.http`; the code is in `mvc/github/brief/`.

## GET /api/github/brief/{groupId}?since=<ISO instant>

For the team's students, its approved mentors and staff (`GitHubTeamRepos.requireReader`); anyone else is 403
`NOT_ON_THE_TEAM` before GitHub is asked.

`since` is optional. Without it the brief starts at the end of the team's last call: the call room's `endedAt`, or
while a call runs (the room forgets the last end when it starts again) the latest time someone left the room before
this call started. Without either it is a week ago. Any since is moved up to `calls.github.brief-max-days` ago and
down to now. A time is cut to its minute, and a week or the limit to the hour, so the reads it names stay the same
between requests and the kit's cache answers them. A since that isn't an ISO instant is 400 `BAD_SINCE`.

The answer:

```
{repo, since, actionsSince, asOf, stale,
 commits: {count, authors: [{login, count, recent}], recent: [{sha7, message, login, url}]},
 pulls: {merged: [{number, title, url, mergedAt}], opened: [{number, title, url, createdAt}],
         waiting: [{number, title, url, days, checks}]},
 issues: {closed, opened},
 checks: {state: passing|failing|pending|none, failing: [names]},
 actions: [{key, issue: {number, title, state, url}}]}
```

- `commits.recent` holds the newest 8; each message is its first line, cut to 120 characters (the last one an
  ellipsis). `authors` lists each login with its count and the first lines of its newest 3 commits, the most commits
  first; a commit made without a GitHub account counts but has no author.
- `pulls.merged` are merged since; `opened` are still open and opened since; `waiting` are open, not drafts, and at
  least `calls.github.review-days` old, oldest first. A waiting pull request's `checks` is null: the brief reads no
  checks per pull request (the radar does).
- `issues` counts the issues closed and opened since (pull requests aren't issues).
- `checks` is the check runs on the default branch's head.
- `actions` maps each action marker in the issue bodies read to its issue (below). The issues are read from three
  hours before since, which `actionsSince` gives: the minutes are posted before a call ends, and an issue opened from
  them while the call still ran is still its line's. A Next steps line posted after `actionsSince` that no action
  names is not on GitHub yet; for an older line the brief can't say, since an issue nobody touched since isn't read.
- `asOf` is when GitHub sent the oldest answer the brief used; `stale` is false.

It costs at most four GitHub reads, all through the kit's cache: the commits since, the pull requests sorted by
update (50), the issues updated since `actionsSince` (100, with their bodies) and the check runs on the default branch. The repo
answer it takes the default branch from is the one the reader keeps anyway.

Refusals are the kit's (`GITHUB_NO_REPO`, `GITHUB_REPO_PRIVATE`, `GITHUB_NOT_FOUND`, `GITHUB_OFF`). When GitHub is
busy or unreachable, the brief is made from the copies the reader kept and comes back as the refusal's copy: 503
`GITHUB_BUSY` or `GITHUB_UNREACHABLE` with `Retry-After`, `stale: true`, `asOf` and `copy` (the brief, with
`stale: true` in it). Without a copy of every read it is the same 503 with no copy.

## Action markers

A Next steps line in a call's minutes becomes a GitHub issue only when a student opens github.com's new-issue page
from it ("Open as issue") and submits it. OCS fills the body with a link back to the team room and a marker,
`<!-- ocs-action:<groupId>:<key> -->`, where `key` is the first ten hex characters of SHA-256 of
`<minutes record id>:<line index>:<text>`, made in the browser. `ActionMarkers` finds this team's markers in the issue
bodies the brief read; a key in two issues belongs to the first one opened. OCS stores nothing new: the minutes line
and the marker are the link.

## GET /api/github/radar[?background=true]

The mentor lounge's Waiting on you, for mentors and staff; anyone else is 403 `NOT_A_MENTOR`.

- A mentor's teams are the capstone teams they are in and approved for (`MentorAccess`). Staff watch the teams of
  the courses whose class groups they are in, or every team when they are in none.
- For each team's saved repo (at most 24), one read of its open pull requests (by creation, 100). A pull request is
  listed when it isn't a draft and asks someone for a review or carries `calls.github.review-label`, oldest first, at
  most 20, each with one check-runs read on its head (null when GitHub can't say now).
- The answer: `{label, refreshMinutes, live, asOf, stale, unread, rows: [{groupId, team, repo, number, title, url,
  createdAt, days, reviewers, labelled, checks}]}`. `unread` counts the repos GitHub couldn't be asked about now;
  `stale` is true when some rows come from the reader's copies. `live` is whether background reads may run.
- The page keeps the mentor's GitHub login (their uid when it is shaped like one, or one they set on the lounge, in
  this browser only) and shows the rows that ask that login or carry the label. The login is never sent to Spring.
- The lounge asks once when it opens (a person's read) and, while `live`, again with `background=true` every
  `refreshMinutes`. A background read stops at `calls.github.background-floor`, and never runs without the school's
  token unless `calls.github.background-without-token` is on: then the rows are the copies, or none.

## Settings

Each has its default in `GitHubBriefProperties`; none needs a line in application.properties.

| Setting | Default | What it does |
| --- | --- | --- |
| `calls.github.brief-max-days` | `30` | The longest a brief reaches back, in days. |
| `calls.github.review-days` | `3` | Days a pull request stays open before the brief lists it as waiting. |
| `calls.github.review-label` | `mentor-review` | The label that asks a team's mentor for a review on the radar. |
| `calls.github.radar-minutes` | `10` | Minutes between the lounge's background refreshes of the radar. |

Call pages read two booleans from `GET /api/calls/settings` (`GitHubLoopSettings`): `githubBrief` (the reader may
ask GitHub, so the lobby's Previously on and Your standup mount) and `githubRadar` (background reads may run too, so
the radar refreshes by itself).

## Who sees logins

Commit and pull request authors and requested reviewers are GitHub logins. The brief and the radar answer them only
to the team, its approved mentors and staff, never to a room TV or a feed. Neither route writes anything; the
reader's memory copy is the kit's (`docs/data-inventory.yml`, "What GitHub says about a team's repository").
