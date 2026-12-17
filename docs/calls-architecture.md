# Calls Architecture Guide

## Overview

`mvc/calls` is the Spring side of video calls on OCS. A call happens in a **room**, and each group,
DM conversation and course has exactly one room, made the first time someone opens it and reused for
every call after. Spring stores the rooms, decides who may join, hands out short-lived passes, and
keeps the safety rules while a call goes on. The media never goes through Spring.

`calls.media` picks what carries the video, behind one interface (`CallMedia`):

- **`mesh`** (the default, `MeshRelay`): the browsers send their video straight to each other over
  WebRTC, and Spring passes the messages they need to connect. No other server is needed; it suits
  calls of up to `calls.mesh.max-people` (8). See "Mesh calls" below.
- **`galene`** (`GaleneModerators`): a [Galène](https://galene.org) server (MIT) forwards the video,
  and Spring keeps a connection of its own to each room in use. Setting it up is in
  [calls-deployment.md](calls-deployment.md).

Everything else (rooms, passes, the safety rules, attendance, the chat's record, moderation) is the
same code for both. Most of this guide describes it with Galène's words (its "connections" and
"kicks"); a mesh call has the same events, from MeshRelay instead.

Calls are **on by default** (`calls.enabled=${CALLS_ENABLED:true}`). With `calls.enabled=false`
every `/api/calls` route answers 404 `{"reason":"calls_disabled"}`, even to a request that would
otherwise be refused, no table is created, and nothing runs at night.

## The parts

| Class | Job |
|---|---|
| `CallMedia` | What carries the video, as the services see it: `ready`, `watch`, `kick`, `kickConnection`, `publish` (the room's people) and `end`. `calls.media` wires `MeshRelay` or `GaleneModerators`. |
| `MeshRelay`, `CallMeshRestController` | Mesh calls: one-use passes, joins (through `CallConnectionService` like a Galène join), passing offers, answers and candidates between pages, what each page sends (muted, stream ids), heartbeats and leaving, all in memory; and the `/api/calls/{id}/mesh/*` routes. |
| `CallApiRestController` | `/api/calls` routes. Checks the off switch, the page origin and the signed-in person, then asks a service. |
| `CallRoomService` | Who may join a room, and the find-or-create of each context's room. |
| `CallTokenService` | A pass: who may join, then the safety rules, then the pass. Also a room display's watch-only pass. |
| `GaleneModerators`, `GaleneModerator` | Spring's connection to each room in use, as the room's only operator: hears joins and leaves, sends kicks and the room's people. |
| `CallConnectionService` | What a join or leave changes: the checks on a new connection, presence, attendance, the room's state, then the rules. |
| `CallDirectory` | The room's people (names, role labels, who is paused, whose shared screen is on the room display), handed to every page in the room. |
| `CallSupervisor` | Keeps the rules during a call (sends a mentor left with students to the lobby), on its own thread, and keeps who a moderator paused. |
| `CallModerationService` | A moderator pausing, resuming or removing someone, picking whose shared screen the room display shows, or ending the call. |
| `CallAttendanceService` | Attendance rows, and the nightly clean-up. |
| `CallEvents`, `CallEvent` | "A call is live" frames on the group's or DM's chat topic. |
| `CallRecords`, `CallRecord` | Each call's start and end as lines in its chat, so the chat keeps a record of its calls. |
| `CallLiveService` | The live calls a person may join, for course pages. |
| `CallPolicy` | The safety rules, as pure functions of the settings and who is connected. |
| `CallPresence` | Who is connected to each room (by Galène connection) and who was removed, in memory, who each pass was made for, which identities are room displays, and whose share each room's display shows. |
| `GaleneTokens`, `CallIdentity` | Galène's pass format, and each person's (and each room display's) opaque identity in Galène. |
| `CallRoomEntity`, `CallAttendanceEntity` + repositories | The `call_room` and `call_attendance` tables. |
| `CallRoomTableInitializer`, `CallAttendanceTableInitializer` | Create the tables on boot when calls are on (ddl-auto is `none`). |
| `CallRequestGuard` | Only OCS pages may call the routes: `X-Origin: client`, an exact origin from `calls.allowed-origins`, JSON on writes. |
| `CallExceptionHandler` | Every refusal as `{"reason": ...}`; a 503 also sends `Retry-After: 30`. |
| `CallsProperties`, `CallPolicySettings` | The `calls.*` and `calls.policy.*` settings, with each default in its field as well as in `application.properties`. |
| `CallRules` | The safety rules as every service applies them: `CallPolicy` over the people in a room plus the supervisors a `CallSupervisionSource` names, then every `CallJoinRule`. |
| `CallKit` and `calls.kit` | The extension points a feature implements as a `@Component` instead of editing the call classes (see "Extending calls"). |
| `CallLifecycle` and `calls.lifecycle` | `CallStarted`, `CallJoined`, `CallLeft` and `CallEnded` as Spring application events, for Galène and mesh alike. |
| `CallDisplayService` | The room display's list of shared screens: the one ask path (show, show-only, the stage), Allow, Not now, Hide. |
| `CallScreenGroup` | A room's screen subgroup on Galène, `<room>/screen`, which TVs watch instead of the call. |
| `CallRelayService`, `CallRelayRestController`, `CallHandChannel` | `POST /api/calls/relay`: a page's app messages to the others in its call, each channel at its own rate; raised hands. |
| `CallSettingsService`, `CallSettingsRestController` | `GET /api/calls/settings` and `/settings/public`: how calls are set up, never a secret. |
| `calls.security` | `CallRoles` (every role the calls code names), `CallKeys` (hashes, compared in constant time), `CallKeyRoute` and `CallKeyAuthenticationFilter` (a TV's, guest's or bot's key instead of a login), `TrustedClientAddress` (the real address behind a trusted proxy), `CallRateLimits` (the calls routes' own limits). |
| `calls.pairing` | Classroom TVs paired with a code: codes, claims, the TV's pass and feed, `SyncedBeats` ([calls-screens.md](calls-screens.md)). |
| `MentorCallAccess` | A mentor is only in the group calls of teams Messages lets them use. |
| `CallsPackage` | Marks the calls packages for `CallExceptionHandler`, so every controller under them answers typed errors. |

## Who may join a room

- **Group room**: the group's members.
- **DM room**: the conversation's participants (`DirectMessageService.isParticipant`).
- **Course room** (`CSA`, `CSP`, ...): members of that course's class group, the group named in
  `courses.class-groups`.
- **Anywhere**: anyone with a role in `calls.policy.supervisor-roles` (teachers and admins), who may
  watch over any room.

Membership is read from the group, the DM or the class group, so a rule those already have applies
to their calls with no calls code. Role names come only from `application.properties` (and, for the
roles the calls code names itself, `CallRoles`).

A feature may vote with a `CallMembershipRule`: any DENY wins, otherwise an ALLOW admits someone the
check above would not, otherwise the check decides. `MentorCallAccess` is one: a mentor is in the call of
a group only while Messages lets them use that group (`MentorAccess`), and never in a DM's or a course's
call. Being admitted is not being let in: the safety rules below still decide when.

## REST operations

Every route needs a signed-in person (the default `/api/**` rule in `SecurityConfig`) and the page
headers the guard checks, except the free routes and the key routes in "Free routes and keys". Galène
has no webhooks, so nothing calls Spring from outside: Spring connects to Galène. Errors are
`{"reason": ...}`.

| Route | Answers |
|---|---|
| `POST /api/calls` `{"contextType":"GROUP","contextKey":"12","purpose":"standup"}` | 200 `{"id","state","title","contextType","contextKey","purpose","participantCount","paused","chat"}`; 400 `UNKNOWN_CONTEXT_TYPE`, `UNKNOWN_PURPOSE` or `invalid_body`; 403 `NOT_A_MEMBER`; 404 `UNKNOWN_CONTEXT` (no such group or DM, or a course not in `courses.class-groups`) |
| `GET /api/calls/{id}` | 200 the same fields, with `media`, `supervisorPresent`, `people` and `serverTime`; 403 `NOT_A_MEMBER`; 404 `CALL_NOT_FOUND`. `people` is `[{"name","roles"}]`, who is connected, and `null` for a mentor while students are in the call without a teacher (`CallRules.maySeeWhoIsIn`) |
| `POST /api/calls/{id}/token` | 200 `{"url","group","token","expiresIn":60,"canModerate","media","iceServers"}` (for mesh, `url` is `"mesh"`, `group` the call's id, the token a one-use pass and `iceServers` the browser's STUN and TURN servers; 403 `ROOM_FULL` when the mesh call has `max-people` others in it); for Galène, `iceServers` is null; 403 `WAITING_FOR_SUPERVISOR`, `WAITING_FOR_SECOND_ADULT`, `PAUSED`, `REMOVED` or `NOT_A_MEMBER`; 503 `MEDIA_UNAVAILABLE` while `calls.galene.*` isn't set or Galène doesn't answer |
| `POST /api/calls/{id}/participants/{identity}/pause`, `/resume`, `/remove` | 204; 403 `NOT_A_MODERATOR`; 404 `PARTICIPANT_NOT_FOUND` (pause someone not connected, resume someone nobody paused); 409 `WAITING_FOR_SUPERVISOR` (resume while the rules would keep them waiting; the pause is over anyway); 503 `MEDIA_UNAVAILABLE` |
| `POST /api/calls/{id}/participants/{identity}/show`, `/show-only`, `/hide` | 204; 403 `NOT_A_MODERATOR`; 404 `PARTICIPANT_NOT_FOUND` (show someone not connected); 409 `DISPLAY_FULL` (`show` at `calls.display.max-shown`); 503 `MEDIA_UNAVAILABLE`. A show asks the student first (see "A room display"); `/show-only` takes every other screen off; `/hide` takes that screen off and clears its Allow |
| `POST /api/calls/{id}/display/allow` | 200 `{"pass"}`: the person allows the screen a moderator asked to show, with a pass into the room's screen subgroup on Galène (`null` under mesh); 404 `NOT_ASKED` |
| `POST /api/calls/{id}/display/leave` | 204: the person says Not now, or takes their own screen off |
| `GET /api/calls/settings` | 200 `{"media","mediaConfigured","feed":{"minPollSeconds"},"features":{...}}` |
| `GET /api/calls/settings/public` | 200 `{"media","features":{...}}` with the Boolean switches only; free, for a TV before it is paired |
| `POST /api/calls/relay` `{"callId","channel","payload","to"}` | 204; 400 `invalid_body`; 403 `NOT_A_MEMBER`, `NOT_IN_CALL`, `NOT_ALLOWED`; 404 `UNKNOWN_CHANNEL`, `CALL_NOT_FOUND`, `PARTICIPANT_NOT_FOUND`; 413 `TOO_LARGE`; 429 `SLOW_DOWN` with `Retry-After`; 503 `MEDIA_UNAVAILABLE` |
| `/api/calls/displays/*` | Pairing classroom TVs: [calls-screens.md](calls-screens.md) |
| `POST /api/calls/{id}/end` | 204; 403 `NOT_A_MODERATOR`; 503 `MEDIA_UNAVAILABLE` |
| `POST /api/calls/{id}/display` | 200 the same fields as a token, with `canModerate` false: a watch-only pass for a room display; 403 `NOT_A_MODERATOR` or `NOT_A_MEMBER`; 503 `MEDIA_UNAVAILABLE` |
| `GET /api/calls/live?course=csa` | 200 `[{"id","title","contextType","count","oneOnOne"}]`: the live calls with someone in them that the caller may join; with `course`, that course's room and its teams' group rooms |
| any route | 401 `unauthorized`, 403 `origin_rejected`, 404 `calls_disabled`; 503 `CALLS_UNAVAILABLE` when the database fails (for example, a table couldn't be created) |

- `contextType` is `GROUP`, `DM` or `COURSE`. `contextKey` is the group's or DM's id, or the course
  (`csa` and `CSA` are the same room).
- `purpose` is one of `calls.purposes` (`meeting`, `standup`, `board`); without one the room gets the first.
  It is chosen when a room opens: opening an idle room again changes it, and a live call keeps the
  purpose it started with.
- `title` is the group's or course's name, and `null` for a DM, whose page names it.
- `media` is `mesh` or `galene` (`calls.media`): the page loads Galène's client only for `galene`.
- `state` is `IDLE` or `LIVE`; `participantCount` counts people, not tabs. `paused` is true while a
  moderator holds the person asking; their page waits in the lobby and asks again.
- `chat` is the chat that keeps the call's record, which the page shows beside the call:
  `{"contextType":"GROUP","contextKey":"12"}` for a group, the DM itself for a DM, and the class
  group's chat for a course (`null` when the course has no class group). See "A record in the chat".
- The room's name (a random UUID) and who first opened the room are never sent; the token's
  `group` is the room's name on Galène, `<calls.galene.group>/<room name>`.
- Two people opening a context's first room at the same moment both get the same room: the unique
  key refuses the second insert, and the controller reads the first one's row.

## Passes and the safety rules

Students are minors and mentors are adults, so `CallPolicy` applies these rules to every token
request. The roles come from `calls.policy.*`. Every account starts with `ROLE_STUDENT`, so each
person counts as the first of these their roles match: a supervisor (`ROLE_TEACHER`,
`ROLE_ADMIN`), a supervised role (`ROLE_MENTOR`), then a minor (`ROLE_STUDENT`).

- A supervised person and a minor are never connected without a supervisor. Whichever of them asks
  second while no supervisor is connected gets 403 `WAITING_FOR_SUPERVISOR`, and the page waits and
  tries again, so neither can see or hear the other.
- One adult alone with one minor: `ALLOW_AND_LIST` (the default) allows it and marks the call;
  `REQUIRE_SECOND_ADULT` makes whoever would start it wait (403 `WAITING_FOR_SECOND_ADULT`). That
  setting applies when someone joins: if the second adult later leaves, the call goes on. With it,
  adults should join before a student who is alone in the room.
- A person a moderator removed gets no new pass for that call (403 `REMOVED`), and one a moderator
  paused gets none until resumed (403 `PAUSED`).

A mentor on a capstone team still waits until a teacher is in the call. `calls.policy.supervised-roles`
is the one setting that changes that: without `ROLE_MENTOR` in it, a mentor counts by their
`ROLE_STUDENT`, like a student, for every rule (the rules no longer see them as an adult, and calls
stop labelling them Mentor). That choice is the teacher's, and needs no code.

Before it reads who is connected, Spring joins the room itself (`GaleneModerators.ready`, below),
so the rules read who is really there; if Galène doesn't answer within 5 seconds the answer is
503 `MEDIA_UNAVAILABLE`.

The pass is a JWT signed HS256 with `calls.galene.key`, in Galène's format: `sub` is the person's
identity (Galène's username for them), `aud` the room's URL on Galène
(`<calls.galene.url>/group/<group>/<room>/`), `permissions` `["present", "message"]` (send and
receive video, and send the call's fast frames, which are Galène user messages), `iat` and `exp`.
Nobody but Spring gets `op`, Galène's operator permission, so no browser can kick people, change
the room's data or see who is connected from where. The pass lasts
`calls.token-ttl-seconds` (60). Galène checks a pass only when someone joins and can't take one
back, so Spring checks every join itself (below).

A person's identity is the first 22 characters of the base64url HMAC-SHA256 of `calls:` + their
uid, keyed with `calls.galene.key`. It stays the same on every join, and Galène never sees a uid,
name or email. Spring remembers who each pass was made for (`CallPresence`), with the roles the
rules name.

## During a call

Galène has no webhooks. Instead Spring keeps a WebSocket of its own to each room in use
(`GaleneModerators`, one `GaleneModerator` per room), joined with an `op` pass made for it (with
`message`, which Galène checks before it passes on Spring's relays). Spring
connects when someone asks for a pass, stays while anyone is in the room, and leaves once the room
is empty and every pass it gave out for it has run out. A connection that drops while people are in
the room is made again every 3 seconds, 20 times; after that the room counts as empty. When Spring
starts, it connects to every room it thinks is live, to catch up with who is in it, and keeps trying
the same way until it does. If Spring can't record what it caught up on, it leaves the room, and
the next pass request connects again.

The group sets Galène's `autokick`: Galène lets nobody but an operator into a room with no
operator, and sends everyone out once the last operator leaves. Spring is the only operator and
joins before it hands out a pass, so a call goes on only while Spring is in it to apply the rules.
When Spring restarts or loses Galène, the people in its calls are sent out with Galène's own
message, and their pages offer Rejoin.

On joining, Galène sends the whole room to Spring; a `setdata` Spring sends right after is answered
after that list, so its answer marks the list as complete. From then on Galène reports each
connection (one browser tab) that joins or leaves, by its client id and the pass's `sub`.
`CallConnectionService` acts on each:

- A new connection is checked first. Someone Spring gave no pass to is sent out with `REJOIN` (their
  page asks for a pass), and someone removed, paused, or whom the rules would make wait now is sent
  out with that reason, so a pass reused after things changed gets nobody in. After a restart, an
  open attendance row says who someone is. Only that one connection is sent out.
- Otherwise the person is present, gets an attendance row (one per person), and the room turns
  `LIVE`.
- When their last connection leaves, their attendance row closes. Ten seconds after the room
  last emptied (so a reload doesn't end the call), presence, removals and pauses for the room are
  forgotten, open rows close, and the room turns `IDLE` with `endedAt` set. Someone joining or
  leaving in those ten seconds starts them over.
- When Spring catches up after its connection dropped, a connection id Galène now lists under
  someone else counts as one person leaving and another arriving, so the newcomer is checked too.
- Attendance is a record, not part of the rules: when a row can't be written, Spring logs it and
  the rules and the room's people still hear about the change. What else that join saved, such as
  the room turning `LIVE`, rolls back with it, and the next join saves it. A catch-up whose saving
  rolls back this way still counts, since Spring knows who is in the room. When it can't read the
  row that says who someone is after a restart, that person is sent out with `REJOIN` to ask for a
  pass.

A send-out is Galène's `kick`, whose message is Spring's reason (`REJOIN`, `REMOVED`, `PAUSED`,
`WAITING_FOR_SUPERVISOR`, `ENDED`); the page reads it to know where to go.

After each change Spring hands every page in the room the room envelope (`CallDirectory`, see "The room
envelope"): for each identity, the person's name, the roles the rules name (for labels), whether a
moderator paused them and whether their shared screen is on the room display (`onDisplay`), with the
raised hands, who watches and the display's state. It goes out as the room's group data, which only an
operator can set, so a page reads names and labels from Spring and never from what another browser
says about itself.

`CallSupervisor` then checks the rules on its own thread, and it sends its kicks outside its lock,
so a slow socket never holds up a pass request. When minors are connected and no supervisor is (the
last teacher left), supervised people are sent to the lobby with `WAITING_FOR_SUPERVISOR`, at once,
or after `calls.policy.supervisor-grace-seconds` when that is above 0; their page waits and comes
back when a supervisor is there. A kick Spring couldn't send is tried again 5 seconds later.

Moderators (`calls.policy.moderator-roles`) can pause, resume and remove someone, or end the call.
A pause sends the person to the lobby and holds them: they get no pass until a moderator resumes
them, and they stay on the room's people as paused, so a moderator can resume or remove them from
there. Resuming while the rules would keep them waiting is 409, and their pause is over either way.
A removal is kept before Spring sends the person out, so it holds even while Galène is down. Ending
sends everyone out with `ENDED` and ends the call.

## Mesh calls

With `calls.media=mesh`, `MeshRelay` is the `CallMedia`. Each browser tab in a call (a "connection")
sends its camera, microphone and screen to every other tab over WebRTC. Spring never sees the media;
it only passes small JSON messages. All of it is in memory: a restart ends every mesh call (on boot
`watchLiveRooms` reports each live room as empty, so it ends 10 seconds later), and pages offer Rejoin.

| Route (`POST /api/calls/{id}/mesh/...`) | Does |
|---|---|
| `join {token}` | Uses up the pass (it must be this person's, for this room, and unexpired: else 403 `PASS_REJECTED`), checks the room isn't full (403 `ROOM_FULL`), and hands the join to `CallConnectionService.joined`, as a Galène join. If that sends the connection straight back out (removed, paused, waiting for a teacher), the answer is 403 with that reason and no other page hears of it. Otherwise 200 `{connection, identity, inbox, peers, people, heartbeatSeconds}`, and every other page gets `peer-joined`. |
| `hello {connection}` | Sends `{"type":"hello"}` to the page's inbox, so the page knows its subscription works before it calls anyone. |
| `signal {connection, to, signal}` | Passes `{description}` or `{candidate}` (at most 64 KB) to another page in the same call, as `{type:"signal", from, identity, signal}`. 400 `invalid_signal`, 404 `PEER_NOT_FOUND`. |
| `state {connection, muted, camera, screen}` | Keeps and forwards whether the page is muted and the ids of its camera and screen streams (only those keys; ids must look like stream ids). |
| `beat {connection}` | The page is still there. Spring checks every `heartbeat-seconds`; a page silent for three of them is sent out with `REJOIN` and has left. |
| `leave {connection}` | The page left (Leave, or `keepalive` as the tab closes). |

Every route checks the same things as `/api/calls` and then that the connection is the signed-in
person's own (404 `NOT_IN_CALL` otherwise), so nobody can speak for someone else's page.

Pages hear Spring on the chat socket (`/ws-chat`), each on its own inbox, `/topic/call-mesh/<inbox>`:
`people` (the room's people, from `CallDirectory`), `peer-joined`, `peer-left`, `state`, `signal`,
`hello` and `kicked` (`{reason}`: Spring's reason, as a Galène kick's message). An inbox is 24 random
bytes Spring hands only to the page that joined, the socket refuses wildcard subscriptions and any
client SEND to a topic (`DirectMessageTopicGuard`), so nobody else can read or fake what reaches it.

A kick, a removal, the supervisor's send-out and the end of the call go through the same
`CallMedia` calls as with Galène: MeshRelay tells the page why, tells the others it left, and reports
the leave to `CallConnectionService` afterwards on the calls thread, as Galène reports leaves after
the fact. A room display needs Galène, since browsers in a mesh only send to people: `/display`
answers 503 `MEDIA_UNAVAILABLE` for mesh.

Settings: `calls.mesh.ice-urls` (STUN by default; add a `turn:` url, with `turn-username` and
`turn-credential`, for networks that block direct connections), `max-people` (8), `heartbeat-seconds`
(10), and `key`, which people's identities are made with (empty picks a random one each boot, which
is fine since a mesh call doesn't outlive Spring).

## A room display

A room display is a screen in a classroom (a TV or projector) that shows a call's shared screens to
the room, like a Ditto receiver. It is either signed in as a moderator, opening the call's display page
(`POST /api/calls/{id}/display`), or a TV paired with a code and nobody signed in on it
([calls-screens.md](calls-screens.md)).

- A student's screen goes on it only after they tap Allow, every time it is shown
  (`calls.display.consent=ASK_FIRST`, the only value). A moderator's show (`/show`, `/show-only`, or a
  feature through `CallDisplayService.ask`) asks; the student's page offers Allow
  (`POST .../display/allow`) and Not now (`POST .../display/leave`). Hide, Not now, the student leaving
  and the call ending take the screen off and clear the Allow, so the next show asks again. Only a
  moderator showing their own screen, who isn't a minor, skips the ask. At most `calls.display.max-shown`
  (4) screens show at once.
- Under Galène, an allowed presenter gets a pass into the room's screen subgroup (`CallScreenGroup`,
  `<room>/screen`) and sends their screen there; displays watch the subgroup, not the call, so a TV
  never gets anyone's camera or microphone, and the presenter is sent out of it (`HIDDEN`) when the
  screen comes off. A mesh call keeps and publishes the same list, but its video needs Galène.
- A display's pass may only watch: its `permissions` are `[]`, Galène's `observe` level. Its identity
  is an HMAC of its own (`calls-display:` + the moderator's uid, or `calls-screen:` + a paired TV's id),
  never a person's, so Spring can tell them apart.
- `CallConnectionService` lets a display in and changes nothing for it: it isn't present, has no
  attendance row, doesn't turn the room `LIVE`, isn't on the room's people, and the safety rules never
  see it. A TV signed in as a teacher is never the supervisor a mentor waits for, and a call still
  ends when its people leave. After Spring restarts it no longer knows the display, sends it out with
  `REJOIN`, and the display page asks for a new pass.
- The display's state is in the room envelope (`display`): who is shown and whether each allowed,
  `max`, `consent`, who is being `asked`, and where the shown screens go (`destinations`, such as
  `room-tv`).

## Extending calls

A feature adds to calls with `@Component`s that implement the `calls.kit` interfaces; `CallKit` finds
them by type each time it is asked, so nothing in the call classes changes:

| Interface | What it adds |
|---|---|
| `CallRoomStateSection` | A key in the room envelope (`name()`, `stateFor(room)`, at most `maxBytes()`); call `CallDirectory.publish(room)` when it changes. |
| `CallDisplayFeedSection` | A key in a paired TV's feed (`feedFor(room, now, supervisorPresent)`, at most `maxFeedBytes()`, 4096); nothing a classroom shouldn't see. |
| `CallRelayChannel` | A relay channel: who may post, the largest payload, the rate, whether TVs draw it, and what to deliver. |
| `CallMembershipRule` | A vote on who may be in a room (above). |
| `CallJoinRule` | An extra rule after `CallPolicy` allowed a join, on a pass request and when the page arrives. |
| `CallSupervisionSource` | Supervisors of a room beyond its call (a teacher watching from the supervision wall); only a supervisor connected to the room counts. |
| `CallFeatureSetting` | A Boolean or Number in `GET /api/calls/settings` (the Booleans also in `/settings/public`); a value of any other kind is left out. |
| `CallServiceIdentityKind` with `CallServiceIdentities` | A pass that isn't a person's (the caption bot, a room device): never counted as a person or supervisor, listed with `service: kind`, in only while a supervisor is. |
| `CallPassGuard` | A check on a device's pass when it arrives (a paired TV's pass works only while it is still paired to that room). |
| `CallKeyRoute` | A route a device, guest or bot calls with a key instead of a login (see "Free routes and keys"). |

A feature that needs to know when calls start, who joins and leaves, and when they end listens for
`CallStarted`, `CallJoined`, `CallLeft` and `CallEnded` (`CallLifecycle`). They come after
`CallConnectionService` did its own work, for Galène and mesh alike; a listener that throws is logged
and the call goes on. A feature whose controllers live outside `mvc/calls` adds its own marker to
`CallExceptionHandler`'s `basePackageClasses`.

## The room envelope

Every page in a call reads one envelope from Spring: under Galène as the room's group data, under mesh
as an inbox frame `{"type":"room","room":<envelope>}`.

```text
{v: 1, seq, serverTime,
 people: {<identity>: {name, roles, paused, onDisplay, supervisor, service, shareOnly}},
 hands: [<identity>, ...] (in the order they went up),
 watchers: {counts: {students, guests}, named: [{name, role}]},
 display: {shown: [{identity, name, allowed}], max, consent, asking: [<identity>], destinations: [...]},
 <a key per CallRoomStateSection>}
```

It is at most 16 KB (`CallDirectory.MAX_BYTES`): when it would be larger, sections are left out, the
largest first, then the watchers' names; people never are. `seq` grows with each envelope, so a page
keeps only the newest.

## The relay

`POST /api/calls/relay` carries a page's app messages to the others in its call (a pointer's position,
a code snapshot, a raised hand). Spring checks that the sender is in the call, that the channel lets
them post, the payload's size, and the sender's rate on that channel (`calls.relay.*-per-second`, a
burst of two), then re-sends it as itself: under Galène a `usermessage` of kind `ocs-relay` from
Spring's connection (into the screen subgroup too for a channel TVs draw), under mesh an inbox frame
`{"type":"relay",...}`. Either way the message is `{channel, from, data, sentAt}`, to everyone in the
call or only to `to`. No page needs Galène's message or operator permission.

The `hand` channel (`CallHandChannel`) keeps the room's raised hands in order: `{action: "raise"}` and
`{action: "lower"}` for your own, `{action: "lower", identity}` and `{action: "lower-all"}` for a
moderator. It delivers nothing itself; the envelope's `hands` changes. A hand comes down when its
person leaves.

The relay's path is exempt from the site's per-address limit (`security.rate-limit.exempt-paths`),
since a pointer may post four times a second; `CallRateLimits` holds each person to each channel.

## Free routes and keys

Five calls requests are free (`permitAll`), and `CallFreeRoutesTest` fails if another appears:
`POST /api/calls/displays/codes`, `GET /api/calls/settings/public`, and, from their features,
`POST /api/calls/guests/invite-info`, `POST /api/calls/guests/join` and `GET /api/calls/privacy`. A key
route is reached with a key instead of a login: `CallKeyAuthenticationFilter`, before the login filter,
turns a valid key on a `CallKeyRoute`'s exact paths into its role (`ROLE_CALL_DISPLAY`,
`ROLE_CALL_GUEST` or `ROLE_CALL_CAPTIONS`, never a person's), refuses a wrong one at once (401), and
lets a request with no key go on to the rules, which refuse it. The handler still checks what the key
may do. Keys travel only in a header, are kept only as SHA-256 hashes, are compared in constant time
and are never logged.

Each route that isn't the default member rule takes three edits, in one ordered calls block: its line
in `data/permissions.json`, its matcher in `SecurityConfig` (before `/api/**`), and its entry in
`SecurityConfig.apiEndpointRolePolicy`. `PermissionsPolicyTest` and `CallFreeRoutesTest` check them.

## Live in the chats

After each join or leave, the group's chat topic (`/topic/group/{id}`) or the DM's
(`/topic/dm/{id}`) gets `{"context":"callServer","callId":5,"state":"live","count":2}`, and
`"state":"ended"` when the room finishes. Chat pages ignore a frame `context` they don't know, so
today's pages are unchanged. The frame has no names and no links, because a client can fake a
frame on a group topic: a page that shows "live" asks `GET /api/calls/{id}` first. Course rooms send
no frame; course pages ask `GET /api/calls/live?course=`. A supervisor may join any room, so
supervisors see every live call there, with the one-adult-one-minor calls marked `oneOnOne`.

## A record in the chat

Each call leaves two lines in its chat (`CallRecords`): one when its room turns `LIVE` ("started a
call"), and one when it ends, with how long it ran and who was there with their roles. A group's call
is recorded in the group's chat and a DM's in the DM. A course's call goes in its class group's chat
(the group named after the course, whose members are the call's), so a course call has a chat beside
it too. Whoever started the call writes both lines; the end comes from the call's attendance (the
first to join started it, and it ran until the last person left), so it is right after a restart.

A line is a plain-text marker in a message's body, like a reply's `[[reply:...]]`, which Messages
draws as one line (`CallRecord`):

```text
[[call:started|<room id>|<GROUP, DM or COURSE>|<context key>]]
[[call:ended|<room id>|<type>|<key>|<started at>|<ended at>|<people>|<how many more>]]
```

The type and key say which call page the line's Join opens. People are `name:roles` (roles
comma-separated), first to join first, each URL-encoded the way a page's `decodeURIComponent` reads
them, so no name can end the marker. As many as fit in a DM's 2,000 characters are listed, and the
last field counts the rest.

- Only Spring writes these. A person's message or edit with `[[call:` in it is refused (400), and a
  record can't be edited or deleted, even by the person it was written for (403), in a group's chat
  and in a DM.
- A group's line goes through `GroupChatRealtimeService.publishRecord`, which saves it under the
  group's lock and sends it like any message. A DM's goes through `DirectMessageService.postRecord`,
  which doesn't mark the DM read for its author, and only a call's start reaches the others' phones
  ("started a call"; the push leaves the marker out).
- The lines are written once the change is saved, on a thread of their own (`calls-records`), so a
  chat that can't be written never holds up the call or the safety rules. Like attendance, a line
  that fails is logged and the call goes on.
- A line stays as long as the chat does. Attendance rows are still deleted after
  `calls.attendance-days`.

## Persistence

- `call_room`: `context_type` and `context_key` unique together, and `room_name` unique.
- `call_attendance`: who was in which room (`call_room_id`, their `identity`, `uid`, the role names
  the rules name), `joined_at` and `left_at`. Rows are deleted at 3:30 every night once they are
  `calls.attendance-days` (30) old.
- `call_display_claim`: a classroom TV's code and pairing, with only hashes of its code and key
  ([calls-screens.md](calls-screens.md)). Finished rows are deleted at 3:30 school time.

The initializers run `CREATE TABLE IF NOT EXISTS` on boot (SQLite and MySQL), only while calls are
on. `call_room` already has `started_at` and `ended_at`, since that statement can't add a column to
a table that exists. If a statement fails, it logs an error and the rest of Spring keeps running,
while `/api/calls` answers 503 `CALLS_UNAVAILABLE`.

On SQLite, Hibernate reports a unique-key failure as `JpaSystemException`; on MySQL it's
`DataIntegrityViolationException`. Code that expects one should catch `DataAccessException`.

## Testing

```bash
./mvnw test -Dtest='Call*Test,Galene*Test'
```

- `CallMeshHttpTest`: mesh calls over the real services: the pass, joining and who hears it, passing
  signals, what a page sends, leaving and going silent, a full call, and Spring sending pages out
  (removed, the safety rules, a refused join, the end of the call, a restart). `CallTestStore.mesh()`
  wires the real `MeshRelay` and records every frame it sends.

- `CallRoomServiceTest`: who may join, and opening rooms (in-memory store, `CallTestStore`).
- `CallApiHttpTest`, `CallModerationHttpTest`, `CallLiveHttpTest`: the routes, the off switch, the
  guard, JSON fields and status codes.
- `CallConnectionServiceTest`: what a join or leave changes, the checks on a new connection,
  catching up after a dropped connection or a restart, a call ending, and a room display changing
  none of it.
- `CallDirectoryTest`: the room's people as pages get them.
- `CallDisplayHttpTest`: a room display's pass, and a moderator picking whose share it shows.
- `CallEventsTest`: the chat frames and their topics.
- `CallRecordTest`, `CallRecordsTest`: the record's marker, and when and where each call's lines are
  written. `GroupChatCallRecordTest` and `DirectMessageCallRecordTest` check that only Spring writes
  them and that nobody can change one.
- `CallPolicyTest`, `CallSupervisorTest`: the safety rules, and sending a mentor to the lobby during
  a call (with a scheduler and clock the test moves, `ManualCallScheduler`).
- `CallPresenceTest`, `CallIdentityTest`, `GaleneTokensTest`: presence, identities and passes.
- `GaleneModeratorTest`, `GaleneModeratorsTest`: Spring's connection to a room against Galène's
  protocol, over a stand-in socket and a stand-in server (`FakeGalene`).
- `CallGaleneFlowTest`: the call services over Spring's real connection to the stand-in server.
- `CallRoomTableInitializerTest`, `CallAttendanceTableInitializerTest`, `CallAttendanceServiceTest`:
  the tables and the nightly clean-up.
- `CallPersistenceTest`: the entities through JPA on a SQLite file, against the initializers' tables.
- `CallExceptionHandlerSliceTest`: the error advice in an MVC test slice (`@WebMvcTest`), which builds
  every controller advice but none of the calls beans; with no `CallsProperties` it answers as if
  calls were off.

- `CallRoomDataTest`, `CallDisplaySubgroupTest`, `CallShareOnlyConnectionTest`: the envelope and its
  sections, the screen subgroup, and screens shown without the call.
- `relay/`, `settings/`, `lifecycle/`, `kit/`, `mentors/`, `security/`: the relay and hands, the settings
  answers, the lifecycle events, service identities, the mentor rule, the roles, the key filter, the
  trusted address and the rate budget (`CallRateBudgetTest`: a minute of a call's posts, and twenty TVs
  behind one address, stay under the site's limit).
- `pairing/`: classroom TVs ([calls-screens.md](calls-screens.md)).
- `CallsPropertiesBinderTest`: every documented `calls.*` key binds, and each default is the safe one.
- `CallsBootTest`: every calls bean starts with the shipped settings on mesh with no Galène settings,
  and on Galène.
- `CallFreeRoutesTest` (in `security/rbac`): only the five free calls requests are free, and each key
  route lets in only its key's role.

`CallTestStore` wires the real call services over in-memory stand-ins (Galène by default,
`CallTestStore.mesh()` for mesh; `transport()` is whichever carries the calls). A feature's test adds
its beans with `with(bean)` instead of editing the store:

```java
CallTestStore store = new CallTestStore().with(new MyRoomSection(...)).with(new MyRelayChannel(...));
```

`PairingTestStore` builds the pairing services on a store this way. `api/calls.http` runs the routes
against a local server with calls turned on.

## Change checklist

- A new column goes in both the entity and its initializer, plus an `ALTER TABLE` for servers that
  already have the table.
- A new purpose goes in `calls.purposes` and in the Pages call page's data.
- A new role rule goes in `calls.policy.*`, never as a role name in the code; a role the calls code
  must name goes in `CallRoles`.
- A new setting gets its default in its `CallsProperties` field and in `application.properties`, and a
  row in the README's calls section and `calls-deployment.md` (`CallsPropertiesBinderTest`).
- A new route that isn't the member default takes its three security edits (see "Free routes and
  keys") and a request in `api/calls.http` or `api/calls-<feature>.http`.
- A feature adds a `calls.kit` `@Component`, not code in the call classes.
