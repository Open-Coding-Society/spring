# Room Displays and Classroom TVs

A room display shows a call's shared screens to a classroom, like a Ditto receiver. A teacher picks
whose screen goes on it; the student is asked first, every time. This guide covers the display's
state and pairing a classroom TV with a code, so the TV needs no login. How calls work overall is in
[calls-architecture.md](calls-architecture.md); the settings are in
[calls-deployment.md](calls-deployment.md).

## What needs what

| | Mesh (`calls.media=mesh`, the default) | Galène (`calls.media=galene`) |
|---|---|---|
| The display's state in the room's envelope (who is shown, who is being asked) | yes | yes |
| Pairing a TV with a code, and its feed | yes | yes |
| Video of the shared screens on the TV | no: browsers in a mesh only send to people | yes, through the room's screen subgroup |

Under mesh, `POST /api/calls/displays/pass` answers with `"media":"mesh"` and never a `pass`: the TV
shows the feed (the room's name, who is shown, each feature's section) and says the video needs Galène.

## The rules

- A student's screen goes on a display only after they tap Allow, every time it is shown
  (`calls.display.consent=ASK_FIRST`, the only choice). At most `calls.display.max-shown` (4) at once.
- A display may only watch. Its pass for the screen subgroup has no permissions, and it is never a
  person: it isn't counted, recorded, or the supervisor a mentor waits for.
- A TV on a classroom wall is seen by the whole room, so its feed has no student's name unless a
  supervisor (`calls.policy.supervisor-roles`) is in the call.
- Pairing is off (`calls.display.pairing-enabled=false`) until a school decides a TV may show a room
  with nobody signed in on it. While it is off, every `/api/calls/displays` route answers 404
  `{"reason":"pairing_disabled"}`.
- A pairing ends at the end of the school day: at most `calls.display.claim-hours` (12, and never
  more), and never after the night's clean-up at 03:30 in `calls.school-timezone`
  (`calls.display.keep-paired-options=TODAY`, the only choice). The clean-up deletes the finished rows.
- Only SHA-256 hashes of a code and a key are stored. A key is sent only in the `Authorization`
  header (`Bearer <key>`), never in a URL, and nothing logs a code or a key.

## Pairing a TV

1. The TV, with no login, asks `POST /api/calls/displays/codes` and keeps the key in its own storage.
   It shows the code.
2. It asks `POST /api/calls/displays/pass` with its key every `passPollSeconds` (2) and gets
   `{"waiting":true,"codeExpiresAt":...}` until a teacher types the code.
3. A teacher types the code on their own device: `POST /api/calls/displays/claim`. A wrong, used or
   run-out code answers the same 404 `CODE_NOT_VALID`. Only teachers and admins reach the route, and
   the handler also answers 403 `NOT_A_MODERATOR` to anyone outside `calls.policy.moderator-roles`.
4. The TV's next pass answer names its screen and room. When the room's call is live, the TV asks
   with `?join=1` (or `{"join":true}`) and, on Galène, gets a watch pass for `<room>/screen`.
5. It asks `POST /api/calls/displays/feed` every `calls.feed.min-poll-seconds` (5) plus up to half a
   second of jitter, and reports its status.
6. The teacher lists, renames, moves, renews or unpairs it. Unpairing or moving sends the TV out of the
   call and the screen subgroup (`UNPAIRED`, `MOVED`); a pass it still holds is refused when it
   arrives, and its key answers 401 `UNPAIRED`, so the TV shows a new code.

## Routes

Free routes are the ones anyone may make (`CallFreeRoutesTest` keeps calls to five). A key route is
reached only through the key filter (`CallKeyAuthenticationFilter`), which turns a valid key into
`ROLE_CALL_DISPLAY`. Every route also needs the page headers `CallRequestGuard` checks (`X-Origin:
client`, an origin from `calls.allowed-origins`, JSON on writes).

| Route | Who | Answers |
|---|---|---|
| `POST /api/calls/displays/codes` | anyone | 200 `{"code","deviceKey","codeExpiresAt","passPollSeconds"}`; 429 `TOO_MANY_CODES` past `open-codes-per-address` (20 per address in a code's life) or `open-codes-max` (500 waiting at once) |
| `POST /api/calls/displays/pass` | the TV's key | waiting: `{"waiting":true,"codeExpiresAt"}`; paired: `{"waiting":false,"media","screen":{"id","name","expiresAt"},"room":{"id","name","contextType","live","media"}}`, plus `"pass"` (a watch pass, the same fields as a call's token) when joining a live call on Galène; 401 `UNPAIRED`; 429 `SLOW_DOWN` with `Retry-After` faster than once every 2 s |
| `POST /api/calls/displays/feed` `{"status":"showing\|starting\|idle","soundBlocked","version"}` | the TV's key | 200 `{"serverTime","features","screen","room","display","sections","pollAgainAt"}`; 400 `invalid_body`; 401 `UNPAIRED`; 409 `NOT_PAIRED_YET`; 429 `SLOW_DOWN` |
| `POST /api/calls/displays/claim` `{"code","contextType","contextKey","keepPaired","name"}` | teachers, admins | 200 a screen; 400 `DM_HAS_NO_DISPLAY`, `KEEP_PAIRED_NOT_ALLOWED`, `NAME_NOT_VALID`, `UNKNOWN_CONTEXT_TYPE`, `UNKNOWN_CONTEXT` (no key); 403 `NOT_A_MODERATOR`, `NOT_A_MEMBER`; 404 `CODE_NOT_VALID`, `UNKNOWN_CONTEXT` |
| `GET /api/calls/displays` | teachers, admins | 200 `{"screens":[screen],"rooms":[{"contextType","contextKey","title"}],"keepPairedOptions":["TODAY"]}`: my screens (every screen for an admin), newest first, and the rooms I can pair with (every class's room for a supervisor, then my groups) |
| `PUT /api/calls/displays/{id}` `{"name"}`, `{"contextType","contextKey"}`, `{"renew":true}` | the owner, admins | 200 a screen; 403 `NOT_YOURS`; 404 `SCREEN_NOT_FOUND` |
| `DELETE /api/calls/displays/{id}` | the owner, admins | 204; 403 `NOT_YOURS`; 404 `SCREEN_NOT_FOUND` |

A screen is `{"id","name","room":{"contextType","contextKey","title"},"claimedAt","expiresAt","mine","lastStatus"}`.
`name` is the teacher's name for it (60 plain characters at most), or the room's when they gave none.
`lastStatus` is `{"status","soundBlocked","version","at"}` from the TV's last feed, or null. Times are
ISO-8601 text.

## The feed

- `display` is the room display's state: `{"shown":[{"identity","name","allowed"}],"max","consent","asking","destinations"}`,
  with every `name` null unless a supervisor is in the call.
- `sections` holds one key per feature that adds a `CallDisplayFeedSection` bean: what the TV shows from
  that feature now, at most `maxFeedBytes()` (4096) of JSON. A section that fails, is too big or is
  empty is left out; the rest still go.
- `pollAgainAt` is null, or a second before a synced beat (`SyncedBeats`): a moment every TV paired with
  the room starts together. A beat starts `min-poll-seconds` + 0.5 s + 1 s after it is set (6.5 s), so
  even a TV at the far end of its jitter hears of it in time. Each TV may ask once more at
  `pollAgainAt` on top of its usual polls.
- While a paired TV's feed has asked within three polls' time (15 s), the display's `destinations` in the
  room's envelope include `"room-tv"`, so the teacher's page knows the TV is on. The first feed in a
  while sends the room's pages a new envelope.

## Limits

The feed, the pass and `POST /api/calls/relay` are exact entries in `security.rate-limit.exempt-paths`,
so twenty TVs behind one school address never share the site's per-address limit, and a TV never
counts as an active user there. Each TV is limited per screen instead (`CallDisplayPolls`): one pass
poll every `calls.displays.pass-poll-seconds`, one feed poll every `calls.feed.min-poll-seconds`, each
up to 250 ms early. `POST /codes` counts per address with `TrustedClientAddress`: the socket's peer, or
`X-Real-IP` only when the peer is one of `calls.trusted-proxies`. `X-Forwarded-For` is never believed.

## Tables

`call_display_claim` (`CallDisplayClaimTableInitializer`, SQLite and MySQL): `code_hash`,
`secret_hash` (unique), `code_expires_at`, `claimed_by_uid`, `context_type`, `context_key`, `name`,
`claimed_at`, `expires_at`, `revoked_at`, `created_at`. A code is paired in one `UPDATE ... WHERE
claimed_at IS NULL AND code_expires_at > now`, so two teachers typing one code can't both pair it.
The TVs' last status and which pass identity is which screen's are kept in memory only.

## Testing

```bash
./mvnw test -Dtest='CallDisplay*Test,SyncedBeat*Test,CallKeyFilterTest,TrustedClientAddressTest,CallFreeRoutesTest,CallRateBudgetTest,CallsBootTest'
```

`PairingTestStore` wires the pairing services over a `CallTestStore` (Galène, or `CallTestStore.mesh()`)
with the table as an in-memory map; `CallDisplayClaimPersistenceTest` runs the real queries on SQLite.
`api/calls.http` has a request for each route.
