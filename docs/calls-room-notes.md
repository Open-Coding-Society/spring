# The room TV takes notes

Off until a school turns it on (`calls.notes.enabled=false`). A moderator presses Take notes; every page in
the call then shows "The room TV is taking notes"; the presenter OKs their screen being in them (or
withdraws); while OK'd, the teacher's call page takes a still of the presenter's shared screen every
`calls.notes.still-seconds` when it changes, and Stop saves the stills with the teacher's headings as one
record. Nothing is recorded or transcribed: stills of an OK'd screen and typed headings are all a record
holds. Everything lives in `mvc/calls/roomnotes/`; the routes are in `api/calls-tools.http`.

## Settings

| Setting | Default | What it does |
|---|---|---|
| `calls.notes.enabled` | `false` | Whether moderators may start notes. Off: 404 `NOTES_OFF`. |
| `calls.notes.retention-days` | `14` | How long a record is kept; the night's purge (03:45 school time) removes older ones. |
| `calls.notes.max-stills` | `40` | The most stills one record may hold (413 `TOO_MANY_STILLS`). |
| `calls.notes.still-seconds` | `20` | How often the teacher's page looks for a changed screen. |

## In the call

| Route | Who | Answer |
|---|---|---|
| `POST /api/calls/{id}/notes/start` | a moderator in the call | `{running: true, ok: []}` |
| `POST /api/calls/{id}/notes/stop` | a moderator in the call | `{running: false, ok: []}`; nothing is saved |
| `POST /api/calls/{id}/notes/ok` | anyone in the call (the presenter) | their identity joins `ok`; 409 `NOTES_WITHDRAWN` after a withdraw |
| `POST /api/calls/{id}/notes/withdraw` | anyone in the call | their identity leaves `ok` for good in these notes |
| `POST /api/calls/{id}/notes/save {headings, stills}` | a moderator in the call | `{recordId}`; the notes end |

While notes run the room envelope's `notes` key is `{running: true, ok: [identities]}`, so every page shows
the banner and the presenter's page shows OK and Withdraw.

The save is JSON: `headings` are `[{at, text}]` (plain text, 1 to 120 characters) and `stills` are
`[{identity, at, image}]` with `image` a `data:image/png|jpeg|webp;base64,` URL of at most 600 KB. The pages
send JSON through `CallsApi`, so a still travels as base64 instead of a multipart part. Spring refuses a
still of a screen that was never OK'd (403 `NOT_OKAYED`) or was withdrawn (409 `NOTES_WITHDRAWN`); the
page discards the stills taken under an OK the moment its presenter withdraws, so a save after a withdraw
carries none of them.

## The record

Two tables, made by `CallRoomNotesTableInitializer` on SQLite or MySQL: `call_room_notes` (the room, title,
who saved it, when, the still count and `notes.md`) and `call_room_note_stills` (each still's bytes and
type). Times are epoch milliseconds, so the purge reads the same in any server time zone.

| Route | Who | Answer |
|---|---|---|
| `GET /api/calls/room-notes/{recordId}` | the room's members, and staff | `{id, title, createdAt, stills, markdown, canDelete}`; `markdown` links its stills as `stills/<n>`; `canDelete` says whether the reader may delete it |
| `GET /api/calls/room-notes/{recordId}/stills/{n}` | the same | the image, `Cache-Control: no-store, private` |
| `DELETE /api/calls/room-notes/{recordId}` | the teacher who saved it, or an admin | 204 |

A heading is escaped in `notes.md`, so it can't add markdown or HTML of its own. When a record is saved,
Spring writes `[[notes|<recordId>]] <title>` into the call's chat as the teacher who saved it
(`CallRoomNotesChatLine`): the group's or DM's chat, or a course's class group's, the same chats its call
records go to. The title's brackets and line breaks become spaces, so it can't add a marker of its own.
A chat that can't be written loses only the line; the record is kept and opens from the room notes page.
