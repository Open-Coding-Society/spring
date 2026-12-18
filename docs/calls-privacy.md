# The calls data sheet

What calls, room TVs, events and the capstone tools keep, written for a school district: for each thing,
where it lives, why, who can read it, how long it stays and how to delete it, plus what is never kept,
where a shown screen goes and the outside services a call can reach. The sheet is one file,
`docs/data-inventory.yml`. Spring serves it, Pages shows it at `/calls/privacy/` (a page anyone can open and
print), and `DataInventoryTest` fails when the code keeps something the sheet doesn't list. Everything is in
`mvc/calls/privacy/`.

## The route

`GET /api/calls/privacy`: the sheet as JSON, for anyone, signed in or not.

| Answer | When |
|---|---|
| 200 `{version, updated, screenRoute, neverKept, outsideServices, entries}` | always, the same for everyone: no counts and nothing about anyone |
| 403 `origin_rejected` | the request didn't come from the OCS pages (`X-Origin: client` and an origin in `calls.allowed-origins`) |
| 404 `calls_disabled` | calls are off (`calls.enabled=false`) |
| 503 `PRIVACY_SHEET_UNAVAILABLE`, with `Retry-After` | the file is missing or broken |

- It is one of the five calls requests anyone may make (`CallFreeRoutesTest`): `SecurityConfig` lets it
  through without an account and `data/permissions.json` lists it under `free`.
- `DataInventorySource` reads the file the first time someone asks and keeps it until Spring restarts, since
  it changes only with a new build. The answer says `Cache-Control: max-age=600`.
- The file is read from the folder Spring starts in: the repository when it runs with `./mvnw`, `/app` in the
  Docker image (the Dockerfile copies the whole repository there). Started anywhere else, the route answers
  503 and logs once which file it looked for; the page then says the sheet comes from the calls server.
- A broken file is never served half read: `DataInventory.parse` refuses a sheet with a part missing, a key
  it doesn't know or a kind it doesn't have, and names it in the warning.

Each entry in `entries`:

| Field | What it says |
|---|---|
| `name` | what is kept, in plain words |
| `kind` | `table` (rows in Spring's database), `column` (lines inside something else, a chat's messages), `memory` (Spring's memory only, gone on a restart), `file`, or `browser` (the visitor's own browser) |
| `where` | where it lives, in plain words |
| `stores` | the names the code uses (below) |
| `fields` | what it holds |
| `purpose` | why it is kept |
| `whoCanRead` | who can see it |
| `retention` | how long it stays |
| `howToDelete` | how it goes |
| `setting`, `default` | the Spring setting that turns it on or sets how long it stays, and its default out of the box (`false` means off until a school turns it on) |

`outsideServices` is a list (`name`, `what`, `when`, `sent`, and `setting` with `default` when one controls
it), so a new service is one more item. Today it names YouTube (the video on the TV), GitHub (Spring
reads a capstone team's public repo for advice receipts, the team room and the GitHub tools in calls)
and the STUN servers a mesh call's browsers use (`calls.mesh.ice-urls`, Google's out of the box).

## `stores`

Each item is a type and a name, so the test can hold it against the code:

| Type | Name | Checked |
|---|---|---|
| `table` | a table | every table the calls and capstone table initializers create and every entity's table is listed, and nothing else |
| `room-state` | a `CallRoomStateSection`'s name | every section (classes and `@Bean` methods) is listed, and nothing else |
| `tv-feed` | a `CallDisplayFeedSection`'s name | the same |
| `memory` | the class that holds it in memory | the class exists |
| `envelope` | a key the room's envelope always has (`people`, `hands`, `display`, `watchers`) | |
| `service` | a `CallServiceIdentityKind` | |
| `relay` | a relay channel | |
| `galene` | a Galène message kind (`ocs-fast`) | |
| `chat-line` | the marker of a line a feature writes in a chat | |
| `local-storage`, `session-storage` | a browser storage key | |

## `DataInventoryTest`

It never starts Spring. `CallsCodeCatalog` reads the application's own compiled classes (never a test's):
it runs every `*TableInitializer` in the calls and capstone packages on an in-memory SQLite and lists the
tables, reads each `@Entity`'s `@Table` name, finds every room-state and TV-feed section (a mock that runs
the real `name()`, or a `@Bean` method run on mocks), and reads every `@ConfigurationProperties` class the
way Spring Boot's binder does, with the default from `application.properties` or the field.

It fails when:

- a table, entity, room-state section or TV-feed section isn't on the sheet, or the sheet lists one that
  doesn't exist;
- an entry has no retention, no way to delete it, or any other part missing;
- a setting the sheet names, in a `setting` field or in its words, doesn't exist, or its default isn't the
  one written;
- a `mentorleads` package exists and the sheet has no mentor leads entry, or the other way round.

A feature that keeps something new adds its entry to `docs/data-inventory.yml` in the same change. A setting
whose default changes changes the sheet too.

## Tests

`DataInventoryTest`, `CallsPrivacyHttpTest` (the route, on MockMvc), `CallFreeRoutesTest` and
`PermissionsPolicyTest`.
