# GitHub showcase: ship moments, Ready for Night at the Museum, built in public

Three ways a capstone team's GitHub work shows up in OCS, all read through the GitHub reader and its rules
(`docs/github.md`: read only, public repos only, one budget). The code is in `mvc/github/ship/`, the routes are in
`api/github-showcase.http`, and the pages are Capstone's (Pages `_projects/systems/capstone/docs/github-showcase.md`).

- **Ship moments**: while a team's call is live, a merged pull request, a push or checks that flip become a banner
  on every laptop in the call, SHIPPED on the team's row of the classroom TV, and a line in the call's minutes.
- **Ready for Night at the Museum?**: six checks a team can fix on GitHub, each with what to do.
- **Built in public**: each team's commits week by week, in its team room and as a slide on the classroom TV.

Nothing here writes to GitHub, keeps anything in the database, or puts a GitHub login on a page or a TV.

## Ship moments

`GitHubShipWatcher` watches a call when all of these hold:

- it is a team's call (a `GROUP` room) and someone is in it;
- the team saved its repo (`GitHubTeamRepos`, the team room's Repo tab);
- `githubShip` is on: GitHub is on and background reads may run (the school's token, or
  `calls.github.background-without-token`). Without it nothing is watched; the Repo tab tells staff why.

The calls' lifecycle events (`CallStarted`, `CallJoined`, `CallLeft`, `CallEnded`) start and stop the watching,
so Galène and the mesh behave the same. When the last person leaves the watch pauses, and when the call ends it is
forgotten. At most `calls.github.watch-calls` calls are watched at once; the newest are kept.

Every `calls.github.watch-seconds` the watcher looks at each watched repo, on its own thread (never the calls
supervisor's), at BACKGROUND priority:

- the default branch (read once per call);
- the default branch's latest 30 commits;
- the 10 most recently updated closed pull requests;
- the head's check runs, on every look: a re-run can turn them without a new commit, and an unchanged answer is
  a 304 for its ETag, which GitHub doesn't count against the token's limit.

What is new since the call started becomes a moment:

| Kind | When | Banner (the page's words) |
|---|---|---|
| `merge` | a pull request merged at or after the call started | Merged · #42 · Split the login form |
| `push` | commits on the default branch that weren't there at the first look, or are dated after the call started (a merge or squash commit is the merge's, not a push) | 3 commits pushed to main |
| `checks` | the head's checks flip between failing and passing (running checks are waited for) | Checks passing again / Checks failing on main |

A call shows at most one banner every 20 seconds. Moments that arrive sooner wait, then show as one banner: merges
outrank checks, checks outrank pushes, so two merges are "2 pull requests merged" and pushes add up. A pull
request's title is cut at 72 characters with an ellipsis.

- **Room state** section `ship` (`GitHubShipSection`): `{seq, holdSeconds, banner: {kind, count, number, title,
  url, branch, state, at}, events: [...]}`, `events` being the last five moments, newest first. `seq` goes up once
  per banner, so a page shows each banner once; the minutes' "Shipped during this call" reads `events`.
- **TV feed** section `ship` (`GitHubShipFeedSection`), through the existing device feed (the display key, that
  room only):
  - the team's own call TV gets `{seq, holdSeconds, banner}` while the call is watched, to play the banner at room
    scale; `banner` is null until the first moment, and a TV plays only a `seq` it didn't see when it loaded, so
    the first moment plays too;
  - a classroom TV (a `COURSE` room) gets `{rowSeconds, teams: [{team, number, title, at}]}`: the teams of that
    class whose merge showed in the last `calls.github.ship-row-seconds`, for the SHIPPED flap on the team's row
    of the pulse board. A push or checks never reaches a classroom TV.

Team names, pull request numbers and titles only: no login, no author, no avatar. A busy or unreachable GitHub
skips a look (the next look catches up); a repo that went private or missing ends the watch.

**The reader's copy.** A person waiting gets the reader's copy for `calls.github.cache-minutes`, but a background
read never does: the watcher's looks always ask again with their ETag (an unchanged answer is a 304, which costs
nothing new), so a moment shows on the first look after it happens, never `cache-minutes` late.

## Ready for Night at the Museum?

`GET /api/github/ready/{groupId}` (the team's students, its approved mentors and staff; `GitHubTeamRepos.requireReader`)
answers `{groupId, repo, passed, total, items: [{id, ok, detail}], asOf, stale}`, read at ASKED priority (a person
is waiting) from GitHub's own fields only. Spring never visits the team's site.

| `id` | Passes when | `detail` |
|---|---|---|
| `readme` | the repo has a README | |
| `description` | the repo has a description | |
| `homepage` | GitHub Pages is on, or the homepage is an `http(s)://` address | |
| `checks` | the default branch's checks pass, or it has none | `{state: none, pending, passing or failing, branch, failing: up to 3 check names}` |
| `pushed` | something was pushed in the last `capstone.ready.stale-days` | `{days}` since the last push |
| `pulls` | no open pull request is older than `capstone.ready.pr-days` | `{number, days}` of the oldest one too old, and `count` of them |

The items always come in that order, and the page words the advice for each. Refusals are the reader's (`docs/github.md`)
plus 403 `NOT_ON_THE_TEAM` and 404 `GITHUB_NO_REPO`; when GitHub is busy or unreachable the answer carries the
team's last checklist as its `copy` (`stale: true`), kept in memory, one per team.

## Built in public

`GET /api/github/timelapse/{groupId}` (team, mentors, staff) answers `{groupId, team, since, from, weeks: [{start,
commits}], commits, merged, partial, asOf, stale}` (`GitHubTimelapseService`):

- `since` is `capstone.timelapse.since`, or August 1 of the current school year when it is blank (or later than today);
- `weeks` start on Monday and run to this week; a commit counts on the day it was made in the school's time zone
  (`calls.school-timezone`), so a week across a clock change keeps its seven days (at most 60 weeks, the newest);
- `commits` counts the default branch's commits since `since`, read in pages of 100, at most
  `calls.github.timelapse-pages` pages; `partial` says the pages ran out first;
- `merged` counts the pull requests merged since `since` among the 100 most recently updated closed ones.

The answer is kept `calls.github.timelapse-hours` per team. The team room reads it at ASKED priority.

**The classroom TV's slide** is off until a teacher turns it on for a class (`GET` and `PUT
/api/github/timelapse/course/{course}` `{on}`, teachers and admins, 403 `NOT_ALLOWED` otherwise, 404
`COURSE_NOT_FOUND` for a class that isn't set up). The switch lives in memory (`GitHubTimelapseScreens`, at most 20
classes), like the screens' channels: a Spring restart turns every slide off again. That is the safe default until
the room TV has signage settings of its own.

While it is on, the class's TV gets feed section `timelapse` (`GitHubTimelapseFeedSection`): `{teams: [{team,
since, from, weeks: [counts, oldest first], commits, merged}]}` for the teams of that class, from what is kept. A TV
poll never waits for GitHub: asking marks the class as wanted, and the service reads its teams again on its own
thread at BACKGROUND priority (so only with `githubLive`) when their copy is older than `timelapse-hours`. Without
it a team keeps its last copy, or stays off the slide until someone opens its team room.

## Settings

The `calls.github.*` keys bind to `GitHubShowcaseProperties` and the `capstone.*` keys to
`CapstoneReadyProperties` and `CapstoneTimelapseProperties`, so they stay out of `application.properties`; set one
as an environment override only to change it.

| Property | Default | What it does |
|---|---|---|
| `calls.github.watch-seconds` | `60` | how often a watched call's repo is looked at (the test setup uses 5) |
| `calls.github.watch-calls` | `10` | the most calls watched at once; the newest are kept |
| `calls.github.ship-hold-seconds` | `6` | how long a banner stays on a laptop |
| `calls.github.ship-row-seconds` | `60` | how long a team's row on the classroom TV says SHIPPED |
| `calls.github.timelapse-pages` | `10` | pages of 100 commits read for a timelapse |
| `calls.github.timelapse-hours` | `6` | how long a team's timelapse is kept |
| `capstone.ready.stale-days` | `7` | a push older than this fails "pushed lately" |
| `capstone.ready.pr-days` | `14` | an open pull request older than this fails "no old pull requests" |
| `capstone.timelapse.since` | blank | the timelapse's first day (`YYYY-MM-DD`); blank is August 1 of the school year |

Pages learn `githubShip` (GitHub on and background reads allowed), `githubReady` and `githubTimelapse` (GitHub on)
from `GET /api/calls/settings` (`GitHubShowcaseSettings`).

## Tests

`./mvnw test -Dtest='com/open/spring/mvc/github/ship/*Test'`. `FakeShowcaseGitHub` stands in for the reader and
`ShowcaseFixture` runs the capstone school (`CapstoneTestTeams`) on Galène and on the mesh, delivering the calls'
lifecycle events to the watcher as Spring does. `ShowcaseGitHubReaderTest` checks the real reader's addresses
against `GitHubStub`.
