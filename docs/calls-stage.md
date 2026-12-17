# The Stage: a Call's Run of Show

A teacher in a call builds a lineup (teams or people, minutes each), presses Start, and runs the show
from the call page, a phone (`/calls/clicker/`) or the keyboard. Every page in the call and every paired
room TV follow along: who is on, the time left, who is next, a feedback QR after each slot and "That's
the show" at the end. The code is in `com.open.spring.mvc.calls.stage`.

## What needs what

| Part | Needs |
|---|---|
| Lineup, slots, timer, clicker, presenter cue, TV band, feedback QR | calls on (either media) |
| A presenter's screen on the room TV | Galène (`calls.media=galene`); under mesh nobody is asked and the TV shows the team, the timer and Up next |
| The room TV following along | a paired TV (`calls.display.pairing-enabled=true`) or a signed-in display |

## The rules

- **Only moderators run it.** `calls.policy.moderator-roles` (teachers and admins). Anyone allowed in the
  call reads it; a mentor sees the run of show and can't change it.
- **One ask path.** When a slot with a person starts, `CallDisplayService.ask` asks them, the same path as
  Show: their screen reaches the TV only after they tap Show it. Next, Blank, Clear, removing them from
  the lineup and the call ending take it off and clear the Allow, so every re-show asks again.
- **No names on the TV.** The TV's copy (the feed's `stage` section) has labels and places only, whether
  or not a supervisor is in the call. A slot added from a person with no team name is "Presenter 2" there.
  A presenter's own name shows only on their pane while their screen is shown (the display list).
- **In memory.** The stage lives in Spring's memory for that call and is cleared when the call ends
  (`CallEnded`). A Spring restart loses it; the lineup panel offers to put it back.

## Routes

All three are member routes (`data/permissions.json`); `CallStageService` checks the moderator and the
room, after `CallApiRestController.signedIn` checks the switch and that the request comes from a page.

| Method | Path | Who | Answers |
|---|---|---|---|
| GET | `/api/calls/{id}/stage` | anyone allowed in the room | 200 `{canRun, stage, serverTime}` (`stage` null when there is none); 403 `NOT_A_MEMBER` |
| PUT | `/api/calls/{id}/stage/lineup` | moderators | 200 `{canRun, stage, serverTime}`; 400 `LINEUP_TOO_LONG`, `invalid_body`; 403 `NOT_A_MODERATOR` |
| POST | `/api/calls/{id}/stage/{action}` | moderators | 200 `{canRun, stage, serverTime}`; 409 `NOT_ON_STAGE`; 404 `UNKNOWN_ACTION`; 403 `NOT_A_MODERATOR` |

`serverTime` is Spring's time when it answered (ISO-8601). The phone clicker (`/calls/clicker/`) isn't
in the call, so it has no room envelope to set its clock by; it times the slot from this instead.

The lineup is `[{id?, label, identity, minutes, topic}]`:

- `label`: a team name or typed label, 1-60 characters (shown as text everywhere), or null when
  `identity` is set.
- `identity`: the person whose screen goes on the TV (from the room's people), or null.
- `minutes`: 1-60; none means `calls.stage.slot-seconds`.
- `topic`: the page the slot's feedback goes to, a path on this site (`/capstone/comet/`), or null for
  no feedback QR after the slot.
- `id`: only for a slot the page already had; Spring keeps good ids and gives the rest new ones.

The person on now stays on, with their slot's start, when a new lineup still has their slot; more minutes
push the slot's end out. A lineup without their slot stops the show.

Actions: `start` (from the first slot), `next`, `previous`, `blank` (or back from blank) and `clear`.
`next`, `previous` and `blank` before Start, and `start` with an empty lineup, are 409 `NOT_ON_STAGE`.
Next during a feedback gap starts the waiting slot at once; Next once the show has finished and Previous on
the first slot change nothing; Previous from the end puts the last slot back on.

## The stage

The envelope's `stage` section and GET's `stage`:

```json
{
  "v": 7,
  "lineup": [{"id": "s1", "label": "Team Comet", "identity": "kQ3…", "minutes": 4, "topic": "/capstone/comet/"}],
  "current": 0,
  "startsAt": "2026-12-16T18:00:06.500Z",
  "startedAt": "2026-12-16T18:00:06.500Z",
  "endsAt": "2026-12-16T18:04:06.500Z",
  "blank": false,
  "feedback": null,
  "finished": null
}
```

- `current` is -1 before Start and `lineup.length` once the show has finished.
- `startsAt` is when every TV switches: the next synced beat (`SyncedBeats`) when a TV watches the room,
  so they all switch together, or now when none does.
- `startedAt` is when the slot's clock starts: `startsAt`, or after a feedback gap.
- `feedback` `{entry, from, until}`: after a slot with a `topic`, the TVs show its QR for 30 seconds
  and the next slot starts when it goes.
- `finished` `{slots, plannedSeconds, ranSeconds, from, until}`: the slots that ran (a slot skipped before
  it began doesn't count), planned against what they took, and the 60 seconds the TV holds "That's the
  show", after the last slot's QR if it had one.

The feed's `stage` section is `{v, total, current, now: {label, position}, next, startsAt, startedAt,
endsAt, blank, feedback: {label, position, topic, from, until}, finished}`, or absent before Start and once
the finished minute is over (the TV goes back to its board).

## Settings

| Setting | Default | What it does |
|---|---|---|
| `calls.stage.slot-seconds` | `300` | A slot's length when the lineup gives no minutes (60-3600) |
| `calls.stage.max-lineup` | `40` | The longest lineup (1-100); longer is 400 `LINEUP_TOO_LONG` |
| `calls.stage.feedback-audience` | `SIGNED_IN` | `SIGNED_IN`: the QR opens the presenter's page for signed-in students. `GUESTS`: it opens `/review` on the event's page for anyone, which needs a teacher to open the Guest Window (Mort's question 3) |

Pages read them from GET `/api/calls/settings` as `stage.slot-seconds`, `stage.max-lineup` and
`stage.feedback-guests` (true for `GUESTS`); the TV gets `stage.feedback-guests` in its feed's features.

## Testing

```
./mvnw test -Dtest='CallStage*Test,PermissionsPolicyTest'
```

`CallStageServiceTest` covers the limits, the ask on stage and its timing, the feedback gap, the finished
readout, the TV's copy and the end of the call on both media; `CallStageHttpTest` the routes, roles and
refusals; `CallStagePropertiesTest` that the documented keys bind. HTTP: `api/calls-stage.http`.
