# Mentor Hour: board calls

A mentor hour is a capstone team's meeting with its mentor, run like a company's board meeting. It is the
team's own group call opened with the purpose `board` (`calls.purposes=meeting,standup,board`). Pages links
to it as `/calls/?group=<id>&purpose=board`; the call page shows a briefing in the lobby, an honest teacher
badge, a shared agenda with a timer, and posts the minutes to the team chat. This file covers what Spring
does for it. The routes are in `api/calls-agenda.http`.

All of it lives in `mvc/calls/agenda/`, and it plugs into the calls kit (see "Extending calls" in
`calls-architecture.md`) without editing any calls service.

## Who gets in: `BoardCallRule`

A `CallJoinRule`, so it runs after `CallPolicy` both when a pass is asked for and when a page arrives.

- A board call belongs to a capstone team: the room's group must be one `data/capstone_groups.json` names
  (`CapstoneGroupMap`). Any other room opened as a board call refuses everybody with `DENY`
  `NOT_A_BOARD_CALL` (403 on `POST /api/calls/{id}/token`). The room itself is harmless: the next ordinary
  open of an idle room sets its purpose back.
- Its mentor waits in the lobby until a teacher is connected (`WAIT` `WAITING_FOR_SUPERVISOR`), even before
  any student is. `CallPolicy` alone lets a mentor into an empty room and makes the second of a mentor and a
  student wait; in a board call the mentor is always the one who waits, so the lobby can say so honestly
  to everyone, and a mentor never sits in a team's room unsupervised. "Supervised" is read the way
  `CallPolicy` reads it: `calls.policy.supervised-roles` or the guest role, unless a supervisor role wins.
- Who may be in the room at all is still `MentorCallAccess` (a mentor only where the chat rules let them
  use the group) and the room's own membership check.

## The agenda: `CallAgendaService`, `CallAgendaSection`, `CallAgendaApiRestController`

The agenda is one shared timer per board call, held in memory, never in a table:

```
agenda: {sections: [{key, minutes}], index, endsAt, running}
```

`index` is the section running now; once the last section is done it equals the number of sections.
`endsAt` is when the running section's time is up (an ISO instant), or null while nothing runs.

| Route | Who | Answer |
|---|---|---|
| `GET /api/calls/{id}/agenda` | anyone allowed in the room | the agenda, or `{sections: [], index: 0, endsAt: null, running: false}` before it starts |
| `POST /api/calls/{id}/agenda/start` `{sections: [{key, minutes}]}` | the team or a moderator, in the call | starts (or starts over); the first section runs from now |
| `POST /api/calls/{id}/agenda/next` | the same | the next section runs from now; after the last, `running: false` |
| `POST /api/calls/{id}/agenda/stop` | the same | `running: false` where it is; the sections stay |

"The team" is the members of the call's group, its mentor included (spring#360 adds approved mentors to the
team's group). A moderator is `calls.policy.moderator-roles`. Refusals, each as `{"reason": ...}`:

- 409 `NOT_A_BOARD_CALL`: the room's purpose isn't `board`.
- 409 `AGENDA_NOT_RUNNING`: Next or Stop with nothing running.
- 403 `NOT_IN_CALL`: steering from outside the call; 403 `NOT_ON_THE_TEAM`: in the call but neither on
  the team nor a moderator (someone another feature let in); 403 `NOT_A_MEMBER`, 404 `CALL_NOT_FOUND`.
- 400 `BAD_AGENDA`: no sections, more than `calls.agenda.max-sections`, a section of fewer than 1 or more
  than `calls.agenda.max-minutes` minutes, a key that isn't a lowercase word with dashes, or a repeated key.

Every change publishes the room envelope (`CallDirectory.publish`), so every page in the call and the room's
TV read the same section and the same `endsAt`; pages count down against the envelope's `serverTime`, so a
fast or slow laptop clock doesn't matter. `CallEnded` clears the room's agenda. A restart of Spring forgets
it too (it is memory only, like the rest of a call's live state); the pages notice the section is gone and
say the agenda was reset.

## The TV: `MentorHourFeedSection`

A `CallDisplayFeedSection` named `mentorHour`: `{teacherHere}` while the paired room's board call is live,
left out otherwise. A TV is seen by anyone in the classroom, so it names a role ("Teacher here", "Waiting
for a teacher" on the Pages side), never a person.

## Settings

| Key | Default | What it does |
|---|---|---|
| `calls.purposes` | `meeting,standup,board` | `board` turns mentor hours on |
| `calls.agenda.max-sections` | `8` | the most sections an agenda may have (1-20) |
| `calls.agenda.max-minutes` | `30` | the most minutes one section may run (1-120) |

## Tests

`./mvnw test -Dtest='com/open/spring/mvc/calls/agenda/*Test'`: `CallAgendaServiceTest` (the timer, the limits,
who steers, clearing on `CallEnded`), `CallAgendaHttpTest` (the routes on Galène and on the mesh, every
refusal), `BoardCallRuleTest` (the mentor waits alone, teams only, both media) and
`MentorHourFeedSectionTest` (no names on the TV).
