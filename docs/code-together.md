# Code together

Most of a student-mentor meeting is about code, and screen-shared code is the worst part of it: blurry on the
TV, too small on a phone, and nobody can point at a line. These routes share the code itself, straight from
GitHub, so everyone reads the same lines at their own size, and put the team's real site and board on the room
TV. The call pages are in Pages' calls system (`docs/code-together.md` there). Everything here lives in
`mvc/calls/code/`; requests are in `api/code-together.http`.

Nothing here runs code: shared code, patches and files are text. A TV shows roles, never names, logins or
avatars. Everything is kept in memory for one call and is gone when the call ends (a Spring restart loses it),
and it all works the same on Galène and on the mesh: it's room state and TV feed sections, not media.

## Reading GitHub for a call

Both routes ask GitHub through github-kit's `GitHubReader` (one budget, one cache, public repos only), and only
for someone in the call: `call` is the call's id. Each person gets `calls.github.person-per-minute` reads a minute
(`CallGitHubShares`, 429 `SLOW_DOWN` with Retry-After past it).

- `GET /api/github/file?call=&url=` (`GitHubFileController`, `CallCodeLinks`): a file link
  (`github.com/<o>/<r>/blob/<ref>/<path>#L10-L40`). The ref is pinned to its commit's sha first, so everyone
  reads the same version even if the team pushes while they talk. The answer is
  `{repo, ref, sha, path, startLine, endLine, firstLine, lines, totalLines, language, permalink}`: at most
  `calls.github.file-window-lines` lines around the chosen lines (from the top when the link chose none), from a
  file of at most `calls.github.file-max-kb`. 422 `GITHUB_FILE_TOO_BIG` or `GITHUB_FILE_BINARY`; github-kit's own
  refusals otherwise (`GITHUB_REPO_PRIVATE`, `GITHUB_NOT_FOUND`, `GITHUB_BUSY`, `GITHUB_LINK_NOT_ALLOWED`).
- `GET /api/github/pull?call=&url=` (`GitHubPullController`, `CallPullReads`): a pull request link. The answer is
  `{url, repo, number, title, state, draft, merged, base, head, headSha, checks: {state, failing}, files: [{path,
  status, additions, deletions, patch, truncated, previousPath}], moreFiles, permalinkBase}`, with at most
  `calls.github.pr-max-files` files and each patch cut at `calls.github.patch-max-kb` (on a line's end) with
  `truncated: true`; a file GitHub sent no patch for is `patch: ""`, `truncated: true`. The author's login is never
  sent. A checks hiccup reads as `checks.state: "unknown"` instead of failing the walkthrough.

## Code by link in the code view

The in-call tools' code channel (`CallCodeSnapshots`) takes two more fields: `first`, the real number of the
text's first line, and `source`, `{repo, path, sha, startLine, endLine}`. Spring checks each part (a repo name, a
path github-kit allows, a 40-character sha) and rebuilds `source.permalink` from them; a source that doesn't
check out is dropped and the code still shares as plain text. The TV's window counts from `first`, and its chip
is `{repo, path, startLine, endLine, sha}` with the repo's name only (an owner can be a person's login) and a
7-character sha.

## Pull request walkthrough

`PUT /api/calls/{id}/walk {url, file, hunk, line}` (`CallWalkController`, `CallWalks`) starts or moves the
walkthrough; `DELETE` ends it. The first sender presents. After that only the presenter moves it, or a
moderator, who takes over by moving it (403 `NOT_PRESENTER` for anyone else). Moves come at most once per
`calls.walk.min-interval-ms` in the long run (two may come at once; 429 `SLOW_DOWN`). `line` is `R<n>` (a line on
the new side) or `L<n>` (the old side). The pull request is read once per walkthrough, so moves never ask GitHub;
`reload: true` from the presenter or a moderator reads it again, for commits pushed since it was opened, and the
room's `headSha` changes so every page reads it again too.

- Room state `walk`: `{url, number, presenter, role, file, hunk, line, seq, headSha}`, a few hundred bytes
  whatever the pull request's size, so a late joiner lands on the same line.
- TV feed `walk`: `{number, title, role, seq, path, status, additions, deletions, header, hunk, hunks, lines:
  [{kind, old, new, text, selected}], more}`: about 12 lines of the current hunk around the selected line (or its
  first change), each cut at 160 characters.

### Review notes

Anyone in the call notes a line on the relay's `review` channel (`CallReviewChannel`, `CallReviews`), at most one
note in 2 seconds: `{path, line, text}`, where `path` is one of the walked pull request's files and `line` is `R<n>`,
a line its patch shows on the new side (an added or unchanged line; a removed line has no place at `headSha`).
Without a walkthrough it's 409 `WALK_NOT_RUNNING`; any other note is 400 `invalid_body`. The text becomes one line
(control characters and runs of spaces become one space) of at most 280 characters.

- The chat: `CallReviewChatLine` writes `[[review|<permalinkBase>/<path>#L<n>]] <text>` into the call's chat as the
  note's author (the group's or DM's chat, or a course's class group's, the way room notes announce themselves). The
  path is percent-encoded, so a `|` or `]` in it can't end the marker. Messages' marker fields follow a `|`, so the
  line is `[[review|...]]` rather than the spec's `[[review ...]]`. Messages draws it with the pages'
  `call-review-line.js`. A chat that can't be written only loses the line; the note's text is never logged.
- Room state `review`: `{url, notes: [{id, path, line, text, role}]}`, the walkthrough's latest 20 notes, or fewer
  when long notes would pass 6 KB (the oldest go first; each is still in the chat), with the author's role and never
  a name, so every laptop marks the line. It empties when another pull request is walked
  through or the call ends. The TV never gets notes.

## Our site on the TV

`PUT /api/calls/{id}/site` (`CallSiteController`, `CallSites`) takes `{url}` to show a site, `{action: "reload"}`,
`{action: "home"}` (back to the first page shown) or `{path}` (a path on the same host); `DELETE` stops it.
Moderators may show a site, so may the presenter on stage, and students when `calls.sites.students` is on; the
one who showed it or a moderator works the remote (403 `NOT_ALLOWED` otherwise). With `calls.sites.enabled` off
every request is 404 `SITE_OFF`.

`SiteRules` decides which links a TV may frame, the same way as the pages' `site-rules.js` (both test
`src/test/resources/calls/site-urls.json`, byte for byte the pages' `tests/fixtures/site-urls.json`): `https`
on a one-label `*.github.io` host or `pages.opencodingsociety.com`, or an exact `calls.sites.extra-hosts` entry
(`host` or `host:port`; plain `http` only for `localhost` or `127.0.0.1` entries, for test setups). No user info,
no port but an extra host's, ASCII only, a path and query of at most 512 characters, and a fragment of letters,
digits and `._~/-` only. Anything else is 400 `SITE_NOT_ALLOWED`.

- Room state `site`: `{url, host, startedBy (a role), by (the starter's identity, for the remote), seq, start,
  loadSeconds}`.
- TV feed `site`: `{url, host, startedBy, seq, loadSeconds}`, for that room's TV only. The TV frames the site in a
  sandboxed iframe and keeps the room screen if it hasn't loaded after `loadSeconds`.

## Board in the room

The call page reads the team's GitHub Projects board itself (Pages' `kanban-board.js`, unchanged). "Show the board
on the TV" posts its summary on the relay's `board` channel (`CallBoardChannel`, `CallBoards`): `{title, columns:
[{name, count, titles}]}`, or `{stopped: true}`. Only the presenter on stage or a moderator may post, once a
second. Spring keeps only the column names, the counts and up to `calls.board.tv-cards` titles a column: anything
else in a post (assignees, avatars) is dropped. Room state `board`: `{title, by}`; TV feed `board`: `{title,
columns}`.

## Pair mode

`PUT /api/calls/{id}/pair {action: start|next|pause|resume, order, mentorCanDrive}` (`CallPairController`,
`CallPairs`); `DELETE` ends it. Anyone in the call (a moderator or a team member) may send it. Drivers are the
team members in the call; mentors drive only with `mentorCanDrive`; teachers, guests and devices never do. `order`,
when sent, must be drivers in the call, each once. Fewer than two drivers is 409 `PAIR_NEEDS_TWO`. A turn lasts
`calls.pair.minutes`; `next` skips anyone who left, and someone who comes back keeps their place.

- Room state `pair`: `{order, minutes, turnStartedAt, turnEndsAt, driver, paused, remainingMs, mentorCanDrive,
  seq}` (times are ISO-8601; `remainingMs` while paused).
- TV feed `pair`: `{turnEndsAt, paused, remainingMs, minutes, seq}`, no identities: the TV says "Driver".

## Settings

None of these are in `application.properties` (each class keeps its default); set them in the environment.

| Setting | Default | What it does |
| --- | --- | --- |
| `calls.github.person-per-minute` | `20` | GitHub reads a person may ask for a minute |
| `calls.github.file-max-kb` | `256` | the biggest file Code by link reads |
| `calls.github.file-window-lines` | `300` | the most lines a shared file sends |
| `calls.github.pr-max-files` | `40` | the most files a walkthrough shows |
| `calls.github.patch-max-kb` | `64` | where a file's patch is cut |
| `calls.walk.min-interval-ms` | `300` | how often the presenter's position may move |
| `calls.sites.enabled` | `true` | Our site on the TV |
| `calls.sites.students` | `false` | students may show a site too |
| `calls.sites.extra-hosts` | blank | more hosts a TV may frame (`host` or `host:port`) |
| `calls.sites.load-seconds` | `8` | how long a TV waits for a site before keeping the room screen |
| `calls.board.tv-cards` | `6` | card titles a TV shows per column |
| `calls.pair.minutes` | `7` | one driver's turn |

`GET /api/calls/settings` gives the pages `walkthrough` (GitHub reads are on), `sites`, `sitesStudents` and
`pair` (Booleans, also signed out) and `walk.min-interval-ms` and `board.tv-cards` (`CodeTogetherFeatures`).

## Tests

`SiteRulesTest`, `GitHubFileHttpTest`, `GitHubPullHttpTest`, `CallWalkHttpTest`, `CallSiteHttpTest`,
`CallPairHttpTest`, `CallBoardChannelTest`, `CallReviewChannelTest` and `CallCodeSourceHttpTest` in `src/test/java/.../calls/code/`, over
`CodeTogetherCall` (the in-call tools' test call with a stand-in GitHub behind the real reader). Each runs on
Galène and the mesh, except the relay channels (board, review notes, code by link), whose relay needs mesh peers the test
store doesn't connect; their state and feeds are the same on both.
