# Calls: guest speakers and Silent Demo Night guests

Two ways an adult from outside the school takes part, both off until a deployment turns them on. The code
is `com.open.spring.mvc.calls.guests`; the pages are the Pages calls system's `/calls/guest/` and
`/calls/watch/`.

- **The outside line.** A moderator of a call invites a guest speaker by name for one talk. The guest
  opens a link, checks their camera and microphone and joins, but only while a teacher is connected:
  until then they wait in the lobby, and the last teacher leaving sends them back to it.
- **Silent Demo Night.** A moderator of every booth's room makes a door code for the event. A guest
  types it on a phone, sees the booths and watches one booth's shown screens, silently, only while a
  teacher is connected to that booth.

## Settings

| Setting | Default | What it does |
| --- | --- | --- |
| `calls.guests.speakers-enabled` | `false` | Moderators may invite guest speakers. Off: every invite route answers 404 `GUESTS_OFF`. |
| `calls.guests.max-invite-minutes` | `90` | The longest talk an invite may be for. |
| `calls.guests.watch-enabled` | `false` | Moderators may make door codes and guests may watch booths. Off: 404 `GUESTS_OFF`. |
| `calls.guests.max-per-room` | `50` | Booth guests watching one booth at a time (409 `WATCH_FULL` after that). |
| `calls.guests.code-hours` | `4` | The longest a door code lasts. |

The defaults live in `CallGuestProperties`, not in `application.properties` (`CallsPropertiesBinderTest`
binds every `calls.*` line there to `CallsProperties`). Set them in the environment, for example
`CALLS_GUESTS_SPEAKERS_ENABLED=true`. Pages read the two switches from `GET /api/calls/settings/public`
(the guest has no account) and the numbers from `GET /api/calls/settings`.

`calls.policy.supervised-roles` needs no change: `CallPolicy` treats `ROLE_CALL_GUEST` as supervised
whatever that setting lists.

## Safety rules

- **Releases first.** An invite needs `releasesOnFile: true` and a door code `mediaReleaseOnFile: true`
  (400 `RELEASES_REQUIRED`): the moderator ticks that media releases are on file for everyone on camera.
  A code keeps when it was ticked (`attested_at`).
- **A teacher is always there.** A guest speaker is `ROLE_CALL_GUEST`: never a moderator, never anyone's
  account. `CallGuestJoinRule` answers WAIT `WAITING_FOR_SUPERVISOR` while no supervisor is connected, on
  both transports, both when the pass is asked for (409, and the page asks again) and when the page
  arrives in the room (refused). When the last teacher leaves, every guest speaker is sent back to the
  lobby with `WAITING_FOR_SUPERVISOR`. A booth pass is given only while a teacher is connected to that
  booth, and the last teacher leaving sends its booth guests out.
- **Watch only.** A booth guest's pass is for the room's screen subgroup (`<group>/screen`), with no
  permissions: they see only screens a presenter chose to show and never a camera, a microphone or a
  student's name. `CallBoothPassGuard` admits the pass in its own booth only, while its code is open and a
  teacher is there. Booth guests are counted in the room's `watchers.counts.guests`, never named.
- **Secrets kept as hashes.** An invite's token (256 random bits, shown once in the link) and a door code
  (eight letters and digits nobody misreads, shown once on the TV) are kept only as their SHA-256, looked
  up by that hash. A guest speaker's mesh key is kept in memory only as its hash. None is ever logged or
  put in a URL: the guest page reads the token from the link's `#invite=` and sends it in a JSON body; the
  key and the door code ride the `Authorization` header.
- **Counted per address.** The two free routes are limited per client address (`CallGuestLimits`,
  `TrustedClientAddress`: `X-Real-IP` counts only from a trusted proxy, and `X-Forwarded-For` never), and
  so are the two booth routes. The guest mesh routes `beat`, `signal` and `state` are exempt from the
  site's rate limit (`security.rate-limit.exempt-paths`) and counted per guest key instead; a page backs off
  on 429 `SLOW_DOWN` with `Retry-After`.
- **Ends on time.** An invite opens 15 minutes before `startsAt` (409 `INVITE_EARLY` before that) and ends
  at `startsAt` + its minutes: the guest is sent out with `INVITE_EXPIRED`. A revoked invite does the same
  at once. A door code's booth guests stop watching when it runs out or is revoked (`CODE_EXPIRED`).

## Media

- The outside line works on both transports. Under Galène the guest gets a present pass for the room's
  group (`ocs/<room>`); under mesh, the pass for the guest mesh routes and a guest key.
- Booth watching needs Galène: the screen subgroup is Galène's. Under mesh the booths still list, and
  `POST /api/calls/guests/watch` answers 503 `MEDIA_UNAVAILABLE`; the page says so in one line.

## Routes

| Route | Who | What |
| --- | --- | --- |
| `POST /api/calls/{id}/invites` | a moderator of the call | `{guestName, organization?, startsAt?, minutes, releasesOnFile: true}`: 200 `{id, token, guestName, organization, startsAt, endsAt}`. The token is answered this once. |
| `GET /api/calls/{id}/invites` | a moderator of the call | The invites still to come or under way, `state` `waiting`, `open` or `used`; never a token. |
| `DELETE /api/calls/invites/{inviteId}` | a moderator of the invite's call | 204; the guest leaves at once. |
| `POST /api/calls/guests/invite-info` | anyone, from an OCS page | `{token}`: `{guestName, organization, title, startsAt, endsAt, opensAt, media}`. Unknown, over and revoked invites all answer 404 `INVITE_EXPIRED`. |
| `POST /api/calls/guests/join` | anyone, from an OCS page | `{token}`: `{media, url, group, token, expiresIn, canModerate: false, callId, key, identity, iceServers, endsAt}` (`key` and `iceServers` under mesh only). 409 `WAITING_FOR_SUPERVISOR`, `INVITE_EARLY` or `PAUSED`. |
| `POST /api/calls/guests/mesh/{join,hello,beat,signal,state,leave}` | a guest key | The mesh steps of `/api/calls/{id}/mesh/*` for the guest's own identity in the invite's room. 401 `INVITE_EXPIRED` for any other key, 503 `MEDIA_UNAVAILABLE` under Galène. |
| `POST /api/calls/guest-codes` | a moderator of every booth | `{eventSlug, roomIds, hours?, mediaReleaseOnFile: true}`: 200 `{id, code, eventSlug, roomIds, expiresAt}`, the code this once. 400 `CODE_NOT_VALID`: slug `[a-z0-9-]`, 1 to 20 rooms, 1 to `code-hours` hours. |
| `GET /api/calls/guest-codes?event=` | a moderator | Their open codes (one event's with `event`); never the codes. |
| `DELETE /api/calls/guest-codes/{id}` | its maker, or staff | 204; its guests stop watching. |
| `POST /api/calls/guests/booths` | a door code | `{eventSlug, expiresAt, media, maxPerRoom, booths: [{roomId, title, live, teacher, showing, watching}]}`. |
| `POST /api/calls/guests/watch` | a door code | `{roomId}`: a watch pass for that booth's screen subgroup. 403 `NOT_A_BOOTH`, 409 `WAITING_FOR_SUPERVISOR` or `WATCH_FULL`, 503 `MEDIA_UNAVAILABLE`. |

Every route checks the page's origin (`Origin` and `X-Origin: client`). The free and key routes are in
`SecurityConfig`'s calls block and in `data/permissions.json` (`free`, and the `call_guest` group for the
eight key routes); the signed-in routes are member routes, and each handler checks the moderator again.

The room envelope's `guests` section names each guest speaker in the call by identity:
`{name, organization, label}`, from their invite (the Pages Guest badge reads it). A guest has no account,
so the envelope's `people` list names them by the same label ("Dr. Rao (UCSD)"): `CallGuestNames` is the
calls kit's `CallParticipantName` for guests, which `CallDirectory` asks for anyone with no uid.

## What it keeps

`call_guest_invite` (`CallGuestInviteTableInitializer`) and `call_guest_code`
(`CallGuestCodeTableInitializer`) hold hashes, names and times only. A row is deleted seven days after it
ended or was revoked, by the next new invite or code. Guest sessions and booth passes live in memory; a
restart forgets them, and a guest's page simply joins again with the link or the code.

Tests: `CallInvitesHttpTest`, `CallGuestJoinTest` (Galène and mesh), `CallGuestMeshTest`,
`CallGuestCodesTest`, `CallGuestPersistenceTest` (SQLite), `CallFreeRoutesTest`, `PermissionsPolicyTest`.
