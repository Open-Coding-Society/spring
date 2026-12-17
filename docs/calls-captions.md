# Captions in a call

Captions ship off and test-only this round (`calls.captions.enabled=false`). When a school turns them on, a
moderator in a Galène call turns captions on for everyone; a caption bot joins the call with a pass that may
only send captions, and every page shows them with a banner that says captions are on. Spring never sees a
caption: lines go from the bot through Galène to the pages (see the last section for what Galène keeps). The real
speech-to-text bot (galene-stt) is a held download; the test setup uses a scripted sender instead
(`caption-runner.cjs`). Everything lives in `mvc/calls/captions/`. The routes are in `api/calls-tools.http`.

## Settings

| Setting | Default | What it does |
|---|---|---|
| `calls.captions.enabled` | `false` | Whether moderators may turn captions on at all. Off: every route answers 404 `CAPTIONS_OFF`. |
| `calls.captions.bot-key` | blank | The caption bot's key (`CALLS_CAPTIONS_BOT_KEY`). Blank: the bot's routes answer 404 `CAPTIONS_OFF`. |
| `calls.captions.languages` | `en` | The languages a moderator may pick. |

GET `/api/calls/settings` carries `captions.enabled`; the key never leaves Spring.

## Turning captions on: `POST /api/calls/{id}/captions {on, language, tv}`

A moderator who is in the call. The room envelope's `captions` key becomes `{on: true, language, tv}` so
every page shows the banner; turning them off removes the key, forgets the bot's identity and kicks the bot
from the call. `GET /api/calls/{id}/captions` answers `{on, language, tv}` to anyone who may join (403
`NOT_A_MEMBER` otherwise), so the lobby says "Captions are on" before Join.

| Answer | When |
|---|---|
| 200 `{on, language, tv}` | done |
| 403 `NOT_A_MODERATOR`, 403 `NOT_IN_CALL` | not a moderator, or not connected to the call |
| 409 `CAPTIONS_NEED_GALENE` | the call runs on the mesh: there is no server to carry captions, so the page hides the control |
| 400 `LANGUAGE_NOT_OFFERED`, 400 `invalid_body` | a language not in `calls.captions.languages`, or no `on` |

## Captions on the room TV

With `tv: true` ("Show captions on the TV"), the envelope's key also names `tvSender`, the identity of the
moderator who ticked it, and the paired TV's feed gets `sections.captions` = `{on: true, language}`. That
moderator's page forwards each line it hears from Galène to relay channel `captions` (`CallCaptionsChannel`:
`{text}`, at most 300 characters, four a second, only from that page, drawn on the TV), so the TV shows the
lines while it watches the room's screen group. Spring passes each line on and keeps nothing; the other pages
ignore the channel, since they hear the lines from Galène themselves.

## The caption bot's key routes

The bot has no account. It sends its key in `X-Caption-Bot-Key`; `CallCaptionsKeyRoute` registers both paths
with spring-kit's key filter (`CallKeyAuthenticationFilter`), which compares a SHA-256 hash of the key in
constant time and gives a valid key `ROLE_CALL_CAPTIONS` (permissions.json group `call_captions`). The
handlers check the key again.

| Route | Answer |
|---|---|
| `GET /api/calls/captions/rooms` | the live calls with captions on and a supervisor connected: `[{id, roomName, language}]` |
| `POST /api/calls/captions/pass {callId}` | a Galène pass for that call whose only permission is `caption` |

A pass for a call is refused with 409 `CAPTIONS_NOT_ON` once captions are off and 409
`WAITING_FOR_SUPERVISOR` while no supervisor is connected (MASTER-PLAN rule 13: a service identity leaves
with the last supervisor). The bot is a service identity of kind `caption-bot`, listed in the room as
"Captions"; when captions go off or the call ends its identity is forgotten, so an old pass gets nobody in.
A wrong key is 401 `KEY_NOT_VALID`; a blank `calls.captions.bot-key` is 404 `CAPTIONS_OFF`.

## Why the banner doesn't say "Nothing is saved"

Checked against Galène 1.2.2's source: a caption is a group chat message of kind `caption`
(`rtpconn/webclient.go`, the `"chat"` case), and every group-wide chat message goes into the group's chat
history (`group.AddToChatHistory`), which keeps the last 50 entries in memory (`maxChatHistory` in
`group/group.go`, also bounded by the group's `max-history-age`) and sends them to everyone who joins later
as `chathistory`. So a late joiner can receive earlier caption lines while the group is up, and the Pages
banner says only "Captions are on." Spring and Pages store no caption text; Galène's in-memory history
empties when the group does. Re-check this paragraph whenever Galène is upgraded.
