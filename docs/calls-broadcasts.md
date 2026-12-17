# Calls: broadcasts to the school's TVs and the student TV station

A teacher puts something on the classroom and hallway TVs they paired (docs/calls-screens.md): a card
(a title and one line), their screen, their camera, or an encoder such as OBS. Students in a group with a
room can propose a station segment, which goes out only once a teacher approves it. The code is
`com.open.spring.mvc.calls.broadcast`; the console is the Pages calls system's `/calls/broadcasts/`, and
each paired TV shows a broadcast in its takeover layer.

## Settings

| Setting | Default | What it does |
| --- | --- | --- |
| `calls.broadcasts.enabled` | `false` | Teachers may broadcast to the TVs they paired. |
| `calls.broadcasts.station-enabled` | `false` | Students may propose station segments (needs `enabled` too). |
| `calls.broadcasts.max-live` | `4` | Broadcasts counting down or live at once, across the school. |
| `calls.broadcasts.max-minutes` | `60` | The longest a teacher's broadcast runs before it ends by itself. |
| `calls.broadcasts.station-max-minutes` | `10` | The longest a student segment may ask to run. |
| `calls.broadcasts.ingest-group` | empty | The Galène group an encoder sends into, under `calls.galene.group` (`ocs-ingest` is Galène's `ocs/ocs-ingest`). Empty: no Encoder source. |
| `calls.broadcasts.title-length`, `card-length` | `40`, `90` | The longest title and card body: they must read across a room. |
| `calls.broadcasts.source-grace-seconds` | `30` | A screen, camera or encoder broadcast ends this long after its console stops asking about it. |

Pages read `broadcasts.enabled` and `broadcasts.station-enabled` from `GET /api/calls/settings` (and a TV
from its feed's `features`). Members also get `broadcasts.title-length`, `broadcasts.card-length` and
`broadcasts.station-max-minutes`, the numbers the station panel counts and offers minutes with; the public
settings carry only the two switches.

Pairing must be on (`calls.display.pairing-enabled=true`): a broadcast goes only to paired screens.

## Media

- A **card** goes out under either media (`calls.media=mesh` or `galene`): it rides the TVs' feed.
- A **screen**, **camera** or **encoder** needs Galène. Under mesh Spring answers 503 `MEDIA_UNAVAILABLE`
  and the console greys those sources out with one line saying why. Each such broadcast has a Galène room
  of its own, `tv-<id>` (Galène's `ocs/tv-<id>`), that Spring joins as its operator, so ending it sends
  everyone out. The page sending it joins with a present pass (`POST /{id}/pass`); each targeted TV joins
  with a watch pass (`POST /api/calls/broadcasts/watch`, on the TV's own key).
- An **encoder** also needs the ingest group: Galène's group `ocs/<ingest-group>`, which accepts H.264
  (WHIP clients send it) and is written by `galene/entrypoint.sh` only when `GALENE_INGEST_GROUP` is set.
  Spring answers 409 `INGEST_OFF` without it. The console shows the encoder's WHIP address
  (`<galene url>/group/ocs/<ingest-group>/tv-<id>/.whip`) and a key that works for
  `calls.token-ttl-seconds`; paste both into the encoder and start it within that time (Galène checks the
  key only when the encoder joins). The key is a WHIP station's: a service identity (`whip-station`),
  which in a call joins only while a supervisor is connected and leaves with the last one, and which for a
  broadcast leaves when the teacher's console goes quiet.

**Deploy step, held:** to turn encoders on, set `GALENE_INGEST_GROUP=ocs-ingest` in the Galène
container's environment (galene/docker-compose.yml passes it; it is unset by default) and
`calls.broadcasts.ingest-group=ocs-ingest` in Spring, then restart both. Galène needs the same key in the
ingest group as in `ocs`, which the entrypoint writes from `GALENE_KEY`. Check it with
`sh galene/entrypoint-test.sh`.

## On air in 6

`POST /api/calls/broadcasts` stamps `startsAt` on a beat every TV in the broadcast's rooms can reach
(pairing's `SyncedBeats`: now + `calls.feed.min-poll-seconds` + the largest jitter + 1 s, 6.5 s at the
defaults) and answers with the server's time, so the console counts down to the server's clock. Each TV's
next feed answers `pollAgainAt` = `startsAt` − 1 s and the poll limiter accepts that early poll; a TV wipes
in only if that answer still lists the broadcast. The console offers **Cancel** until `startsAt` − 2 s
(`cancelUntil`); an end before the TVs' confirming poll is recorded as `CANCELLED`, and no TV shows it.

## Each screen's state

The console's overview gives every screen of a broadcast a state from that TV's feed polls:
`SHOWING` (it polled in the confirming window or after, and the beat has passed), `STARTING`, or
`OFFLINE` with `offlineSince` (no poll in three poll intervals). `soundBlocked` is true when the broadcast
has sound and the TV reported that it can't play sound. An ended broadcast says how many screens showed
it (`showing`).

## Routes

| Route | Who | What |
| --- | --- | --- |
| `GET /api/calls/broadcasts` | staff | The console: `serverTime`, `media`, `limits`, `sources`, the teacher's screens (an admin's: every screen), `live` and `ended`. |
| `POST /api/calls/broadcasts` | staff | `{kind: CARD\|SCREEN\|CAMERA\|ENCODER, title, card?, screens?, releasesOnFile?, audio?}`; no screens listed means every screen the teacher paired. 400 `RELEASES_REQUIRED` for a screen, camera or encoder without `releasesOnFile: true`. |
| `POST /api/calls/broadcasts/{id}/pass` | staff, the broadcaster | The present pass, or an encoder's `{whipUrl, token, expiresIn}`. 403 `NOT_YOURS` for anyone else. |
| `POST /api/calls/broadcasts/{id}/end` | staff | Ends it (before the beat: the Cancel). |
| `POST /api/calls/broadcasts/watch` | a paired TV's key | `{id}`: the TV's watch pass for a broadcast with media that goes to it. |
| `POST /api/calls/broadcasts/requests` | members | A station segment: `{groupId, kind: CARD\|SCREEN, title, card?, minutes, screens: SCHOOL\|COURSE}`. It replaces the student's waiting one. |
| `GET /api/calls/broadcasts/requests` | staff | Requests, waiting first; `?course=` keeps one class's. |
| `GET /api/calls/broadcasts/requests/mine` | members | The student's own requests and their states (`WAITING`, `APPROVED`, `LIVE`, `DECLINED`, `CANCELLED`, `ENDED`). |
| `POST /api/calls/broadcasts/requests/{id}/approve` | staff | `{releasesOnFile}` (required for a screen segment): it starts on the next beat under the student band. |
| `POST /api/calls/broadcasts/requests/{id}/cancel` | the student, or staff | Cancelled by its student, declined by a teacher; an approved segment ends. |
| `POST /api/calls/broadcasts/requests/{id}/pass` | the student | The present pass for an approved screen segment. |
| `PUT /api/calls/displays/{id}/channels` | staff | `{school, courses}`: whether a screen takes school segments, and other classes' segments it takes. |

The TV's feed carries a `broadcast` section, `{live: [{id, kind, band, title, card, audio, startsAt, endsAt,
screens, watch}]}`, with every broadcast going to a screen in the TV's room; a TV shows only those that list
its screen. The band is `TEACHER` or `STUDENT`: a role, never a person's name.

Errors: 404 `BROADCASTS_OFF` (off), 403 `NOT_STAFF`, 400 `BAD_BROADCAST` (kind, title, card or minutes),
400 `RELEASES_REQUIRED`, 503 `MEDIA_UNAVAILABLE`, 409 `INGEST_OFF`, 409 `TOO_MANY_BROADCASTS`, 409
`NO_SCREENS`, 404 `SCREEN_NOT_FOUND`, 404 `BROADCAST_NOT_FOUND`, 403 `NOT_YOURS`, 403 `NOT_ALLOWED` (a
station request from outside the group).

## What it keeps

Broadcasts, station requests and screen channels live in memory. When Spring restarts every broadcast
ends and every request is forgotten; the TVs return to their board on their next poll, and the console
shows no live broadcast. Nothing is recorded.

Tests: `CallBroadcastHttpTest`, `CallBroadcastStationTest`, `CallBroadcastWhipStationTest`,
`CallBroadcastBootTest` (mesh and Galène), and `sh galene/entrypoint-test.sh`.
