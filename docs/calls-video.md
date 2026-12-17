# A video on the TV, and pointer, ink and code in a call

## Video, not pixels

Off until a school turns it on (`calls.video.enabled=false`). Sharing a YouTube tab sends choppy pixels with
no sound; instead a moderator sends the link, and every screen (the room TV, and anyone who presses Watch
along) runs its own player in sync. It lives in `mvc/calls/video/`, in memory per call, cleared when the call
ends.

| Setting | Default | What it does |
|---|---|---|
| `calls.video.enabled` | `false` | Off: 404 `VIDEO_OFF`. |
| `calls.video.students` | `false` | Whether the presenter on stage may send a video too (moderators always may). |
| `calls.relay.video-per-second` | `2` | How often the remote may send its state (429 `SLOW_DOWN`). |

| Route | Who | Answer |
|---|---|---|
| `PUT /api/calls/{id}/video {link}` | a moderator in the call (or, with `calls.video.students`, the presenter on stage now; anyone else 403 `NOT_PRESENTER`) | the video `{videoId, start, playing, position, volume, captions, stampedAt, startedBy}` |
| `POST /api/calls/{id}/video/state {playing, position, volume, captions?}` | the sender or a moderator | the new state, stamped with server time and sent on relay channel `video`; `captions` turns YouTube's captions on the TV on or off (left out: unchanged) |
| `GET /api/calls/{id}/video` | anyone who may join | the state, or 204 |
| `DELETE /api/calls/{id}/video` | the sender or a moderator | 204; `{stopped: true}` on channel `video` |

`CallVideoLinks.parse` keeps only an 11-character video id (`[A-Za-z0-9_-]{11}`) and a start time. It accepts
`https` links on exactly `www.youtube.com`, `youtube.com`, `m.youtube.com`, `youtu.be` and
`www.youtube-nocookie.com`, with the paths `/watch?v=`, `/<id>` (youtu.be), `/shorts/<id>`, `/embed/<id>` and
`/live/<id>`, and `t` or `start` as seconds or `1h2m3s` (at most a day). Anything else is 400
`VIDEO_LINK_NOT_ALLOWED`. The cases live in `src/test/resources/calls/video-links.json`, byte-identical to
the Pages fixture `tests/fixtures/video-links.json`. A paired TV reads the video in its feed (`sections.video`,
without the sender's identity; `startedBy` is a role).

## The pointer and the ink

A pointer's positions and a drawing's points ride the call's own channel (Galène's or the mesh's data
channels) at up to `calls.pointer.per-second` (20). The room TV gets a copy through relay channels `pointer`
and `ink` (`CallPointerChannel`, 512 bytes a message, at most `calls.relay.pointer-per-second` = 4 a second),
drawn on the TV. Only a moderator may send a Clear (`{clear: true}`, 403 `NOT_ALLOWED` otherwise); anyone may
undo their own stroke. Spring writes the sender's `role` ("teacher", "mentor" or "student") into every copy it
delivers, so the TV labels a pointer or a stroke with a role a page can't claim for itself.

| Route | Who | Answer |
|---|---|---|
| `POST /api/calls/{id}/pointer/mute` | a moderator in the call | `{muted: true}`; the relay refuses everyone else's pointer and ink |
| `POST /api/calls/{id}/pointer/unmute` | the same | `{muted: false}` |

The envelope's `pointer` key is `{muted: true}` while muted. `pointer.per-second`, `pointer.ink-seconds` (4)
and `pointer.ink-max-strokes` (24) reach the pages through GET `/api/calls/settings`.

## Share code, not pixels

A snapshot of the shared code goes on relay channel `code` (`{language, title, line, text}`, at most
`calls.relay.code-per-second` = 1, the page waits a second after the last keystroke first; `text` at most
`calls.code.max-bytes` = 16384 bytes, 413 `TOO_LARGE`). The latest is kept for late joiners and the TV
(`CallCodeSnapshots`, in memory, gone when the call ends). Code is text: nothing runs it.

| Route | Who | Answer |
|---|---|---|
| `GET /api/calls/{id}/code` | anyone who may join | `{from, role, language, title, line, text, sentAt}`, or 204 |
| `DELETE /api/calls/{id}/code` | the sharer or a moderator | 204; `{stopped: true}` on channel `code` |

The envelope's `code` key is `{identity, language, title}`. A paired TV's feed (`sections.code`) has twelve
lines around the sharer's line (`lines`, `first`, `line`, `total`), each cut at 160 characters, and the
sharer's role, never a name.
