# Mentor hours: a verified ledger

A mentor's hours count only when a teacher could see them: the minutes a mentor was in a call while at least
one supervisor (`calls.policy.supervisor-roles`, teachers and admins by default) was connected too. Spring
writes those minutes when the call ends; a teacher or admin then approves or rejects each one. Pages shows the
ledger at `/calls/mentor-hours/`. The routes are in `api/mentor-tools.http`.

Everything is in `mvc/calls/hours/`.

## How an hour is written: `MentorHoursLedger`

- It listens for `CallEnded`, which both transports publish the same way (Galene and the mesh), with every
  attendee's connected stretches.
- A mentor is `MentorRules.isMentorRoles`: the mentor role and no teacher or admin role.
- The supervisors' stretches are merged first, so a minute two teachers shared counts once, and a mentor's
  own stretches are merged too (two tabs, a rejoin). Only the overlap counts; minutes alone with students
  never do.
- Fewer than `mentor-hours.min-minutes` (default 5) supervised minutes write nothing. Otherwise one PENDING row
  goes into `mentor_hours`, keyed by the call room, the mentor and the call's start, so the same call is never
  written twice.
- A ledger that cannot write logs a warning with the room id and returns: the call has ended either way.

`MentorHoursTableInitializer` creates `mentor_hours` when calls are on (times are epoch milliseconds, so it runs
on SQLite and MySQL).

## Routes and who may use them

| Route | Who | What |
|---|---|---|
| `GET /api/mentor-hours/mine` | a mentor (403 `NOT_A_MENTOR`) | their hours newest first, with `pendingMinutes`, `approvedMinutes`, `monthApprovedMinutes` (school time zone) |
| `GET /api/mentor-hours?status=pending\|approved\|rejected\|all` | teachers, admins (403 `NOT_STAFF`) | every mentor's hours; 400 `BAD_STATUS` |
| `POST /api/mentor-hours/{id}/approve {minutes, note}` | teachers, admins | approves once (409 `NOT_PENDING`); minutes default to the measured ones and never exceed them (400 `BAD_MINUTES`) |
| `POST /api/mentor-hours/{id}/reject {note}` | teachers, admins | rejects once, with a note (400 `NOTE_REQUIRED`) |
| `GET /api/mentor-hours/log?uid=` | staff for anyone; a mentor only for themselves (403 `NOT_YOURS`) | the approved hours, the printable log; 404 `PERSON_NOT_FOUND` |

Every row names its call room (`room.type`, `room.key`, `room.title`), so the page links an hour to the call's
record in the team's chat. Notes are at most 500 characters (400 `NOTE_TOO_LONG`). The routes sit behind the
calls page check (`Origin`, `X-Origin: client`, JSON writes) and the calls off switch.

## Setting

| Property | Default | What it does |
|---|---|---|
| `mentor-hours.min-minutes` | `5` | the fewest supervised minutes that make a pending hour (1 to 240) |
