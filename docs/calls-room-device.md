# The Room Joins the Call

A paired room TV with a camera and a microphone can join its room's call as the room itself, so
people at home see and hear the classroom. It is never a person: it has no account, no roles, and it
is never counted as a student or as the teacher a mentor waits for. Pairing a TV is in
[calls-screens.md](calls-screens.md); the settings are in [calls-deployment.md](calls-deployment.md).

## The rules

- Off by default (`calls.room-device.enabled=false`). When a school turns it on, each paired TV is
  still off until the teacher who paired it, or a moderator of its room, turns it on from
  `/calls/screens/`. Which TVs are on is kept in memory: a restart turns every one off.
- The room device is a service identity (`RoomDeviceKind`, kind `room-device`, label "Room device").
  Spring admits it only while a supervisor (`calls.policy.supervisor-roles`) is connected, lists it in
  the room's people with `"service":"room-device"`, and sends it out with `WAITING_FOR_SUPERVISOR`
  when the last supervisor leaves, under Galène and the mesh alike (`CallServiceIdentities`).
- Its pass is for the room's own call with `present` permission only: it can't moderate, and its pass
  works only while its TV is still paired with that room and its room device is on
  (`RoomDevicePassGuard`). Turning it off or unpairing the TV sends it out at once.
- Under the mesh it takes a place of its own among `calls.mesh.max-people`; when the call is full it
  gets no pass and the TV stays a TV.
- While it sends, the room's envelope and the TV's feed carry `"room-device":{"live":true}`, and the TV
  and every call page show the banner "This room's camera and mic are in the call" for as long as it
  lasts. Nothing records it.

## Routes

Every route also needs the page headers `CallRequestGuard` checks. They are member routes in
`permissions.json`; who may is checked in the handler.

| Route | Who | Answers |
|---|---|---|
| `GET /api/calls/displays/{id}/room-device` | the teacher who paired the TV, or a moderator who may join its room | 200 `{"enabled"}`; 403 `NOT_YOURS`, `NOT_A_MEMBER`; 404 `ROOM_DEVICE_OFF` (the setting is off), `SCREEN_NOT_FOUND` |
| `PUT /api/calls/displays/{id}/room-device` `{"enabled":true\|false}` | the same | 200 `{"enabled"}`; the same refusals |

The TV's own pass for the call comes from `POST /api/calls/displays/pass?join=1`: when its room's call
is live, its room device is on and a supervisor is connected, `RoomDeviceService.presentPass(screenId,
room)` gives it. That needs the one-line hook in `CallDisplayPassService` described in the lane's
handoff; until it lands, a TV gets only its watch pass.

## What the TV and the call pages read

| Where | Name | What |
|---|---|---|
| The room's envelope (every call page) | `room-device` | `{"live"}`: whether a room device is connected now. Left out while the setting is off |
| The TV's feed | `room-device` | the same |
| The TV's feed | `tv` | `{"groupId","course","schoolTimezone","reloadAt","pollSeconds","peopleCount","startedAt","endedAt"}`: the room by its group id or course (the TV's board matches events by them, never by name), the school's time zone, the next 03:45 in school time for the TV's morning reload, how often to poll, and a count of the people in the call, never their names (`RoomTvFeedSection`) |
| `GET /api/calls/settings` | `room-device.enabled` | the setting |

## Settings

| Setting | Default | What it does |
|---|---|---|
| `calls.room-device.enabled` | `false` | Whether a paired TV's camera and mic may join its room's call at all |

## Testing

```bash
./mvnw test -Dtest='CallRoomDeviceTest,RoomTvFeedSectionTest,PermissionsPolicyTest'
```

`CallRoomDeviceTest` pairs a TV over a `PairingTestStore` and checks the routes, the pass, the guard,
leaving with the last supervisor (Galène and mesh) and the mesh's max-people. `api/calls-room-device.http`
has a request for each route.
