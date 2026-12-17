# Team pulse (andon)

Each capstone team has a light for the day: on track, stuck but it can wait, or blocked. The team sets it
from its Team Room on Pages, a teacher sees every team's light on `/capstone/pulse/` (blocked first) and
says "On my way", and a classroom TV shows the course's teams with their shapes. This file covers what
Spring does. The routes are in `api/capstone-extras.http`.

It lives in `mvc/capstone/andon/` and rides on the calls API: each route starts with
`CallApiRestController.signedIn`, so it needs `calls.enabled=true`, an OCS page's request (`Origin` in
`calls.allowed-origins`, `X-Origin: client`, JSON on writes) and a signed-in person. With calls off every
route answers 404 `calls_disabled`.

## Who may do what

A team is a group `data/capstone_groups.json` names (`CapstoneTeams`). Any other group answers 404
`TEAM_NOT_FOUND`.

- Set the light: a student on the team (`CallRoles.isMinor` and a member) or staff (teacher or admin).
  Mentors join the team's group through the project's approval (spring#360), but a mentor only reads: 403
  `NOT_ON_TEAM`.
- Read the light: the team, its mentors and staff (403 `NOT_ON_TEAM` for anyone else).
- Read the reason and who set it, say "On my way", read the history: staff only (403 `NOT_STAFF`).

## Today's light

A light belongs to the school day it was set on (`calls.school-timezone`). Before a team sets one today, its
`color` is `null` ("No light set"), so every day starts with no lights and nobody has to clear them.

| Route | Who | Answer |
|---|---|---|
| `PUT /api/andon/{groupId}` `{color, reason}` | a student on the team, staff | the team's light |
| `GET /api/andon` (`?group=` or `?course=`) | members, mentors, staff | `{serverTime, refreshSeconds, course, canAcknowledge, teams: [...]}` |
| `POST /api/andon/{groupId}/acknowledge` | staff | the team's light, `acknowledged: true` |
| `GET /api/andon/history` (`?course=`, `?from=`) | staff | `{serverTime, from, entries: [...]}`, newest first |

A light in `teams` is `{groupId, team, color, setAt, acknowledged, acknowledgedBy, acknowledgedAt, canSet}`;
staff also get `reason` and `setBy`. `GET /api/andon` with `group` reads that team; with `course` (a class
group such as CSA, in any case) the teams of that course the person may read; with neither, every team for
staff and a person's own teams otherwise. An unknown course reads as no teams.

- `color` is `GREEN`, `YELLOW` or `RED` (400 `INVALID_COLOR` otherwise). The reason is for yellow and red,
  at most 200 characters after trimming (400 `REASON_TOO_LONG`); green keeps none.
- The same colour and reason again adds no row and keeps the teacher's "On my way". A new colour or reason is
  a new row, which the teacher hasn't answered yet.
- "On my way" answers today's yellow or red light (409 `NOTHING_TO_ACKNOWLEDGE` for green or none). Saying it
  twice changes nothing.
- `from` is an instant (`2026-12-16T17:00:00Z`) or a date (`2026-12-16`, the start of that school day); 400
  `INVALID_FROM` for anything else. Without it the history is everything kept. At most 1000 entries.

## The classroom TV: `AndonFeedSection`

A paired TV's feed has an `andon` section for a course room (`contextType` COURSE) once one of the course's
teams set a light today: `{teams: [{team, color, acknowledged}]}`, every team of the course by name (at most
24), `color` null for a team with none. A TV is read by the whole room, so the section holds team names and
colours only, never a reason or a person's name. A team room's TV and a call between two people have none.
A team is in a course when its group's `course` is that course, or when one of its students is in the
course's class group.

## The table: `capstone_andon`

`AndonTableInitializer` creates it at boot when calls are on (`ddl-auto` is off; the SQL runs on SQLite and
MySQL): `id`, `group_id`, `color`, `reason`, `set_by_uid`, `set_by_name`, `set_at`, `acknowledged_by_uid`,
`acknowledged_by_name`, `acknowledged_at`, times in epoch milliseconds. Every change is a row, so the history
is the table. Rows older than `capstone.andon.history-days` go on the next change.

## Settings (`AndonProperties`, `capstone.andon.*`)

| Key | Default | What it does |
|---|---|---|
| `capstone.andon.wall-refresh-seconds` | `15` (5 to 300) | how often the pulse wall reads again; `GET /api/andon` hands it to the page as `refreshSeconds` |
| `capstone.andon.history-days` | `120` (1 to 3650) | how many days of changes `capstone_andon` keeps |

Refusals come back as `{"reason": ...}` through `CallExceptionHandler`, which names `AndonPackage` in its
`basePackageClasses`; a database failure is 503 `CALLS_UNAVAILABLE`.

Tests: `./mvnw test -Dtest='Andon*Test,PermissionsPolicyTest'`.
