# The supervision wall

`/calls/wall/` lets a teacher watch up to `calls.wall.max-rooms` live calls at once, hear one of them, and
join any of them for real. It lives in `mvc/calls/wall/`; the routes are in `api/calls-tools.http`.

## Settings

| Setting | Default | What it does |
|---|---|---|
| `calls.wall.max-rooms` | `6` | The most calls one wall shows (400 `WALL_FULL`). |
| `calls.wall.counts-as-supervision` | `false` | Whether a teacher watching from the wall counts as a supervisor in the calls it shows. Off: only a teacher in the call itself supervises it, so the wall never lets a mentor into a students' call. |

## Routes (staff only, in the filter and in `CallWallService`)

| Route | Answer |
|---|---|
| `POST /api/calls/wall/passes {callIds}` | a tile per call: `{callId, title, contextType, live, count, pass}`; `pass` only for a live call |
| `POST /api/calls/wall/listen {callId}` | `{listening}`: the one call whose sound the wall plays, or none with `callId: null` |
| `DELETE /api/calls/wall` | 204; the wall's identity is forgotten, so its passes get nobody in again |

Each pass is a Galène pass on the call's own group (MASTER-PLAN rule 11) with no permissions: it receives
and sends nothing. It is issued to an identity of the wall's own (`CallIdentity.ofKind("wall", uid, …)`),
never the teacher's call identity, and that identity is remembered as a watcher of kind `wall`, so each
room's envelope carries `wall: {watching: [names], listening: [names]}` and the room can say "Ms. Lee is
watching from the wall". Adults are named; nothing else about the wall is shown.

`CallWallSupervision` is a `CallSupervisionSource`: it names the wall's watchers as supervisors only when
`calls.wall.counts-as-supervision` is on.

On the mesh there is no server to watch through: passes answer 409 `WALL_NEEDS_GALENE`, and the wall page
lists the live calls with their counts and Join (`GET /api/calls/live`).

## Live calls I am in: `GET /api/calls/live/mine`

For Share this box on a lesson's runner: `[{id, title, contextType, media}]`, the live calls the signed-in
person is connected to right now (`CallLiveMine`, in `mvc/calls/sharing/`). A person in no call gets `[]`.
