# The help line

A capstone team's students put an ordinary Help Desk request on their team's help line; the team's own mentor
answers it with a visit. The line names teams and ticket numbers, never a student, a description or a lesson,
so it can show on a classroom TV. Everything is in `mvc/calls/helpline/`; Help Desk's own table and files are
not changed, and its requests are read only through `HelpDeskService`.

## The link: `help_request_teams`

`HelpLineTableInitializer` creates `help_request_teams` when calls are on: one row per request put on a team's
line (its id is the ticket number), the team's group, the course, who linked it and, once answered, who
visited and when. A request is on one team's line at most.

`POST /api/calls/help-line/requests/{id}/team {groupId}` links a request right after Help Desk filed it. Only
its own student (403 `NOT_YOUR_REQUEST`), only a student (`CallRoles.isMinor`; a mentor or teacher gets 403
`NOT_A_STUDENT`), only a group `data/capstone_groups.json` names (400 `NOT_A_TEAM`; a class group is not a team)
that the student is on (403 `NOT_ON_THE_TEAM`), only while the request is open (409 `NOT_WAITING`), only once
(409 `ALREADY_LINKED`). If the link fails, the request stays an ordinary Help Desk request.

## The queue

`GET /api/calls/help-line/queue?course=` (any member): the team requests still open in Help Desk and not yet
visited, in Help Desk's own order (most urgent, then longest waiting): `{course, waiting, next, teams: [{ticket,
team, waitedMinutes, requestId, groupId}]}`. A blank course means every course; a code the site doesn't use is
400 `BAD_COURSE`. A mentor also gets `visits`, their open visits with when each ends.

## The TV: `helpLine`

`HelpLineFeedSection` adds `helpLine` to the feed of a TV paired to a course's room: `{course, waiting, next,
teams: [{ticket, team, waitedMinutes}]}`, at most five rows, no request or group ids. Nothing while no team
waits, so the TV's signage shows instead; a team's room adds nothing.

## Visits

`POST /api/calls/help-line/requests/{id}/visit`: the team's mentor answers a ticket (`requireMentor`, 403
`NOT_A_MENTOR`; a mentor `MentorAccess` refuses for that group gets 403 `NOT_YOUR_TEAM`).

- The ticket leaves the line (409 `ALREADY_VISITED` for a second visit, `NOT_WAITING` once Help Desk closed it).
- The mentor posts "Coming to help with help line #13. I'll join the team call once a teacher is in." in the
  team's chat, as themselves. A chat that fails never undoes the visit.
- A visit opens for `calls.mentors.visit-minutes`; a mentor may have `calls.mentors.max-visits` open at once
  (409 `TOO_MANY_VISITS`). Visits are kept in memory: a restart closes them, the safe side.
- `HelpLineVisitAccess`, a `CallMembershipRule`, votes ALLOW for that mentor and that team's room while the visit
  is open, and no vote otherwise. It never refuses, any DENY still wins (`MentorCallAccess`), and it never skips
  `CallPolicy`. The answer's `teacherHere` says whether a teacher is in the team's call now.
- `HelpLineVisitWait`, a `CallJoinRule`, keeps the visiting mentor in the lobby until a teacher is in, even before
  any student is, on Galene and on the mesh alike. `CallPolicy` alone lets a mentor into an empty call (whoever
  comes second waits), so without it the mentor would sit in the team's call by themselves. It holds while the
  visit is open; a teacher who also has the mentor role never waits.

## Settings

These are `calls.*` keys that do not bind to `CallsProperties`, so they stay out of `application.properties`
(`CallsPropertiesBinderTest` binds every documented `calls.*` key there strictly); set them as environment
overrides (`CALLS_MENTORS_VISIT_MINUTES`).

| Property | Default | What it does |
|---|---|---|
| `calls.mentors.visit-minutes` | `20` | how long a visit lets the mentor in (1 to 120) |
| `calls.mentors.max-visits` | `1` | visits one mentor may have open at once (1 to 5) |
