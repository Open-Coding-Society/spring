# Every Laptop Is the Screen

The lap screen puts the room TV's shown screens on the class's own laptops, for a student who sits
far from the TV or a class that has no TV. A teacher opens it from the call; each laptop then watches
`/calls/lap/` on its own. How the room TV and its shown screens work is in
[calls-screens.md](calls-screens.md); the settings are in [calls-deployment.md](calls-deployment.md).

## What needs what

| | Mesh (`calls.media=mesh`, the default) | Galène (`calls.media=galene`) |
|---|---|---|
| The lap screen | no: a mesh call has no screen subgroup, so every route answers 503 `MEDIA_UNAVAILABLE` and the room has no `lap` section | yes, through the room's screen subgroup |

## The rules

- A laptop only watches. Its pass is for the room's screen subgroup (`<group>/screen`) with no
  permissions, under a name of its own (`CallIdentity.ofKind("lap-screen", uid, key)`), never the
  person's name in the call. It sees only the screens their presenters allowed onto the room TV, and
  never a camera or a microphone.
- Teachers and admins may watch any room they may join, at any time.
- A mentor may watch only while a teacher is connected to the call (`WAITING_FOR_SUPERVISOR`). When
  the last teacher leaves, every mentor's laptop is sent out at once with the same reason.
- Students, and anyone else who is not staff, may watch only when `calls.watch.students-allowed` is
  true (403 `WATCH_STAFF_ONLY` otherwise) and a moderator opened the lap screen (409 `WATCH_CLOSED`
  otherwise). Off by default: a school turns it on once it has decided students may see each other's
  shown screens on their own laptops.
- At most `calls.watch.max-per-room` (60) laptops watch one room, counted once connected (409
  `WATCH_FULL`). The same laptop asking again is never refused.
- Closing the lap screen sends every student's laptop out of the screen subgroup (`WATCH_CLOSED`), and a
  pass it still holds is refused when it arrives (`CallLapPassGuard`). A pass works only in the room it
  was for. Whether a room's lap screen is open is kept in memory: a restart or the call's end closes it.
- The room's people never list a laptop. The room's envelope counts them in `watchers`: students as a
  number, adults by name and role, as every watcher is counted. While a laptop watches, the display's
  `destinations` include `"lap-screen"`, so a student being asked hears that classmates' laptops will
  show their screen too.

## Routes

Every route also needs the page headers `CallRequestGuard` checks (`X-Origin: client`, an origin from
`calls.allowed-origins`, JSON on writes). They are member routes in `permissions.json`; who may is
checked in the handlers.

| Route | Who | Answers |
|---|---|---|
| `POST /api/calls/{id}/lap/open` | moderators (`calls.policy.moderator-roles`) who may join the room | 204; 403 `NOT_A_MODERATOR`, `NOT_A_MEMBER`; 404 `CALL_NOT_FOUND`; 503 `MEDIA_UNAVAILABLE` |
| `POST /api/calls/{id}/lap/close` | the same | 204; 403 `NOT_A_MODERATOR`, `NOT_A_MEMBER`; 404 `CALL_NOT_FOUND` |
| `POST /api/calls/{id}/watch` | anyone who may join the room, by the rules above | 200 a watch pass (`{"url","group","token","expiresIn","canModerate":false,"media":"galene"}`, `group` ending in `/screen`); 403 `NOT_A_MEMBER`, `WATCH_STAFF_ONLY`, `WAITING_FOR_SUPERVISOR`; 404 `CALL_NOT_FOUND`; 409 `WATCH_CLOSED`, `WATCH_FULL`; 503 `MEDIA_UNAVAILABLE` |

## The room's `lap` section

`{"open": true|false, "watching": <laptops connected now>}` in the room's envelope, which Spring sends
to every page in the call, under Galène only (`CallLapSection`). The teacher's Lap screen panel reads it
to show the switch and the count.

## Settings

| Setting | Default | What it does |
|---|---|---|
| `calls.watch.students-allowed` | `false` | Whether students may watch the lap screen at all; staff always may |
| `calls.watch.max-per-room` | `60` | The most laptops watching one room |

Both are in `GET /api/calls/settings` as `watch.students-allowed` and `watch.max-per-room`.

## Testing

```bash
./mvnw test -Dtest='CallWatchHttpTest,PermissionsPolicyTest'
```

`CallWatchHttpTest` runs the routes over a `CallTestStore` (Galène, and `CallTestStore.mesh()` for the
503). `api/calls-watch.http` has a request for each route.
