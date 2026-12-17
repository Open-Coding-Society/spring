# An Event's Room

An event page on Pages can name a call room in its front matter (`room: {group_id: 12}` for a group, or
`room: {course: CSA}` for a class). The page then shows when the room opens, Join while it's open and, after
the event, the team's chat. This page is what Spring keeps for it: the event's times on the room (its
window) and, when a school turns it on, a rule that keeps students to them.

## Windows

When a teacher or admin opens the event page before the event ends, the page opens the room
(`POST /api/calls`) and saves the event's times on it (`PUT /api/calls/{id}/windows`). There is one window
per event page per room (`sourceKey` is the page's permalink), so opening the page again moves the same
window instead of adding one. Times come from the page's front matter (`calls.events.time-source=FRONT_MATTER`,
Mort's question 6); Flask's Event Service can be another source later.

| Method | Path | Who | Answers |
|---|---|---|---|
| PUT | `/api/calls/{id}/windows` | teachers and admins (`NOT_A_MODERATOR` otherwise) allowed in the room | 200 the window |
| GET | `/api/calls/{id}/windows` | anyone allowed in the room (`NOT_A_MEMBER` otherwise) | 200 the windows that haven't ended |
| DELETE | `/api/calls/{id}/windows/{windowId}` | teachers and admins | 204 |

The body is `{sourceKey, title, startsAt, endsAt, timezone}`: an event permalink (`/events/<slug>/`), a title
of at most 200 characters, ISO instants with the end after the start, at most a day apart and not already
past, and a real time zone. Anything else is 400 `BAD_WINDOW`. A window reads back with `opensAt`, the start
less `calls.events.window-lead-minutes`. The call's lobby shows "This room is for Capstone Demo Day,
1:00 – 3:00 PM" from it (Pages' `panel-event-window.js`). Windows that ended more than 30 days ago are
deleted the next time one is saved on the room.

The table is `call_event_window` (`CallEventWindowTableInitializer`, made at start-up when calls are on, on
SQLite and MySQL).

## Keeping students to the window

| Setting | Default | What it does |
|---|---|---|
| `calls.events.enforce-windows` | `false` | on: a room refuses students and mentors outside its windows on a window's day (`OUTSIDE_WINDOW`) |
| `calls.events.window-lead-minutes` | `10` | the room opens this long before a window's start |
| `calls.events.time-source` | `FRONT_MATTER` | where the times come from |

Off, the default, the windows only say when the room is for the event; nobody is refused. On,
`CallEventWindowRule` (a `CallJoinRule`, so the same for a Galène pass and a mesh pass) refuses a student or
a mentor who asks to join on a day a window touches (in the event's time zone) unless a window of that day
is open: from the lead before its start to its end. Teachers and admins are never refused. Every other day
the room is the team's or the class's as always, and a room without windows is never touched, so a team's
everyday room only closes around its own event.

Keep `calls.events.window-lead-minutes` and the event pages' `room.open_minutes` the same (both 10 by
default), so the page's banner and Spring agree on when the room opens. Both settings are also in
`GET /api/calls/settings` (`events.enforce-windows`, `events.window-lead-minutes`), and the Boolean in
`/settings/public`, for a page that wants to say whether the room is kept to its window.

Try it with `api/calls-events.http`.
