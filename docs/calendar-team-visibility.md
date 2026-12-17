# Who Sees a Team's Calendar Events

A team's calendar event is an event whose `groupName` is a group that isn't a class group
(`courses.class-groups`: CSA, CSP, CSH, CSSE), such as a capstone team's "Jarvis3000". Who sees one is a
setting, because Mort hasn't decided it yet (question 5):

| `calendar.team-events-visible-to` | Who sees a team's events |
|---|---|
| `SIGNED_IN` (the default) | everyone signed in: today's calendar, unchanged |
| `MEMBERS` | the team's members (its mentor too, who is in its group), teachers and admins |

Everything else keeps its own rule under both settings:

- Class events (`groupName` CSA and the rest), events with no group, and a `groupName` no group has (a
  label such as "CS Pathway") show as they always have.
- A personal event (an `individual` set) shows only to that person, whatever group it names.
- With nobody signed in, `MEMBERS` shows no team's events.

A team is the group named exactly as the event's `groupName`, with spaces around it ignored; membership is
compared without regard to case. The calendar page saves the group's own name, so the two match.

## Where it runs

`CalendarEventService.visibleTo(events, uid)` is the one rule every read of `/api/calendar` that returns
events goes through: the controller's `filterForCurrentUser` hands every list to it, and it applies the
personal rule and then `CalendarTeamVisibility`. Saving, editing and deleting events are unchanged, and so
are the routes and their permissions. Background work that reads the calendar directly (moving a break
day's events, backups) never goes through it, so it still sees every event.

`CalendarTeamVisibilityTest` lists every `@GetMapping` of `CalendarEventApiRestController`: a new GET route
fails the test until it is either checked there (it returns events, so it must hide a team's event from a
non-member) or listed as one that returns no events (breaks and the appointment count).

## Turning it on

Set `calendar.team-events-visible-to=MEMBERS` in `application.properties` (or
`CALENDAR_TEAMEVENTSVISIBLETO=MEMBERS` in the environment, Spring's form of the same name) and restart
Spring. Nothing is migrated:
turning it back to `SIGNED_IN` shows every event again.
