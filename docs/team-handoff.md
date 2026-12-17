# Team handoff and reflections

When a capstone team hands its project to the next one, it leaves notes: what works, what's next, the
gotchas and the links. A teacher links them to the team taking the project on, which reads them as "From the
last team" in its Team Room on Pages. A reflection is one person's look back, posted into the team chat. This
file covers what Spring does. The routes are in `api/capstone-extras.http`.

It lives in `mvc/capstone/handoff/` and rides on the calls API: each route starts with
`CallApiRestController.signedIn`, so it needs `calls.enabled=true`, an OCS page's request (`Origin` in
`calls.allowed-origins`, `X-Origin: client`, JSON on writes) and a signed-in person. With calls off every
route answers 404 `calls_disabled`.

## Who may do what

A team is a group `data/capstone_groups.json` names (`CapstoneTeams`); any other group answers 404
`TEAM_NOT_FOUND`. Writing (the handoff, a reflection) takes a student on the team (`CallRoles.isMinor` and a
member) or staff: a mentor, though a member of the team's group, reads only (403 `NOT_ON_TEAM`). Reading
takes the team, its mentors, staff, or a member of the team a teacher linked the handoff to. Linking is for
staff (403 `NOT_STAFF`).

| Route | Who | Answer |
|---|---|---|
| `GET /api/capstone/handoff/{groupId}` | the team, its mentors, staff, the inheriting team | the team's handoff and the ones linked to it |
| `PUT /api/capstone/handoff/{groupId}` `{works, next, gotchas, links}` | a student on the team, staff | the same, with `recorded` |
| `POST /api/capstone/handoff/{groupId}/inherit` `{toGroupId}` | staff | the same; `toGroupId: null` unlinks |
| `POST /api/capstone/handoff/{groupId}/reflection` `{text}` | a student on the team, staff | `{recorded: true}` |

The answer is `{groupId, team, canEdit, canLink, handoff, fromLastTeam}`. `handoff` is the team's own notes,
`{works, next, gotchas, links, updatedBy, updatedAt, inheritedBy}` (`inheritedBy` is `{groupId, team}` or
null), or null before anyone saves. `fromLastTeam` lists the handoffs linked to this team, each with the
`groupId` and `team` it came from. The inheriting team reads the handoff alone (`fromLastTeam` is then empty).

- Each note is at most 2000 characters after trimming (400 `HANDOFF_TOO_LONG`). Up to ten links (400
  `TOO_MANY_LINKS`), each an `http` or `https` address with a host, at most 300 characters (400
  `INVALID_LINK`); blank ones are dropped.
- Saving puts a `[[handoff]]` line in the team chat (`GroupChatRealtimeService.publishRecord`, as the person
  who saved), unless the previous save was under half an hour ago, so a burst of edits makes one line.
  `recorded` says whether a line went in. The chat lives in S3: when it can't save, the handoff is still saved
  and `recorded` is false.
- Linking needs a saved handoff (404 `NO_HANDOFF`) and another team (404 `TEAM_NOT_FOUND`, 400 `SAME_TEAM`).
- A reflection's words are trimmed, at least one character and at most 2000 (400 `EMPTY_REFLECTION`,
  `REFLECTION_TOO_LONG`), and go into the team chat as `[[reflection]] <words>`, escaped as text with line
  breaks as `<br>`. When the chat can't save it the answer is 503 `CHAT_UNAVAILABLE`, so the page keeps the
  words to send again.

Pages reads the two kinds of line with `RecordMarkers` (`[[handoff]]` and `[[reflection]]`), so the timeline
and the trimester view show them.

## The table: `capstone_handoff`

`TeamHandoffTableInitializer` creates it at boot when calls are on (`ddl-auto` is off; the SQL runs on SQLite
and MySQL): `id`, `group_id` (unique: one handoff per team), `works`, `next_steps`, `gotchas`, `links` (one
per line), `updated_by_uid`, `updated_by_name`, `updated_at`, `inherited_by_group_id`, `linked_by_uid`,
`linked_at`, times in epoch milliseconds.

Refusals come back as `{"reason": ...}` through `CallExceptionHandler`, which names `TeamHandoffPackage` in
its `basePackageClasses`; a database failure is 503 `CALLS_UNAVAILABLE`.

Tests: `./mvnw test -Dtest='TeamHandoff*Test,PermissionsPolicyTest'`.
