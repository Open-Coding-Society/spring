# Calls Deployment Guide

By default calls need no setup: `calls.media=mesh` has the browsers send video straight to each
other, with Spring passing their connection messages over the chat socket (`/ws-chat`, which must
already be reachable for Messages). The only thing worth adding is a TURN server for networks that
block direct connections between browsers (some school networks): put its `turn:` url in
`CALLS_ICE_URLS` (comma-separated, after the STUN urls) with `CALLS_TURN_USERNAME` and
`CALLS_TURN_CREDENTIAL`. Galène's own relay (below) can serve as one. `CALLS_ENABLED=false` turns
calls off.

The rest of this guide is for `calls.media=galene` (`CALLS_MEDIA=galene`), for calls bigger than
`calls.mesh.max-people` or a room display. Those video calls need a [Galène](https://galene.org)
server next to Spring. Galène (MIT) forwards each
person's video to the others; Spring never carries media. Spring signs a short pass for each person
and keeps a connection of its own to each call, so Galène needs no accounts and calls nothing back.
This guide sets one up and turns calls on. How the calls code works is in
[calls-architecture.md](calls-architecture.md).

What calls keep, where, for how long and who can see it is in [calls-privacy.md](calls-privacy.md): the
data sheet Spring serves to anyone at `GET /api/calls/privacy` and Pages shows at `/calls/privacy/`. Spring
reads it from `docs/data-inventory.yml` in the folder it starts in, which the Docker image has.

## Production with Docker

This does steps 1 to 3 below for you, on Spring's server or a server of its own. Do it in this order.

1. **DNS:** point `galene.opencodingsociety.com` at the server.
2. **Firewall** (AWS security group): open 80/TCP, 443/TCP, 1194/TCP and UDP, and 40000-49999/UDP.
3. **`.env`** in the Spring directory. Make the key with the command in step 2 below. `GALENE_TURN` is
   the server's public IP, which a cloud server behind NAT can't find for itself:

   ```text
   GALENE_URL=https://galene.opencodingsociety.com
   GALENE_KEY=<the key>
   GALENE_TURN=<public IP>:1194
   CALLS_MEDIA=galene
   ```

4. **Start Galène.** It stops with a message if a value is missing or malformed:

   ```bash
   docker compose --env-file .env -f galene/docker-compose.yml up -d --build
   ```

5. **HTTPS:** copy `nginx_galene.conf` into nginx's sites, then:

   ```bash
   sudo certbot --nginx -d galene.opencodingsociety.com
   ```

6. **Rebuild Spring** so it reads `.env`. A plain `docker compose restart` doesn't:

   ```bash
   docker compose up -d --build
   ```

7. **Check:** signed in on the Pages site, `GET /api/calls/live` answers `[]`, not
   `404 {"reason":"calls_disabled"}`.
8. **Turn on the page:** set `enabled: true` under `calls:` in the Pages `_config.yml`, then try a
   call (step 5 below).

A server of its own needs only this repo's `galene` directory, `nginx_galene.conf` and a `.env` with
the first three lines; steps 6 to 8 still happen on Spring and Pages.

## 1. Build Galène

Galène is one Go program. Build it at the release tag (Go 1.24 or later):

```bash
git clone --branch galene-1.2.2 --depth 1 https://github.com/jech/galene.git
cd galene
CGO_ENABLED=0 go build -ldflags='-s -w'
```

For a server of another kind, set `GOOS` and `GOARCH`, for example
`CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build -ldflags='-s -w'` for an ARM server.

## 2. Make the key

Spring signs passes with an HS256 key that Galène also holds. Make one, 32 random bytes in base64url:

```bash
openssl rand -base64 32 | tr '+/' '-_' | tr -d '='
```

Keep it secret: anyone with it can sign a pass into any call. It goes in two places below and
nowhere else.

## 3. Set up the server

On a small server of its own (a `c7g.large` on AWS fits a club or class pilot), with a DNS name such
as `galene.opencodingsociety.com` pointing at it, copy the `galene` binary and the `static`
directory, and make `data` and `groups` next to them.

`data/config.json` lets the Pages site's browsers in:

```json
{
    "allowOrigin": ["https://pages.opencodingsociety.com"]
}
```

`groups/ocs.json` is the one group every call lives under. Each call is the subgroup
`ocs/<room>`, made when the first person joins and gone when the last leaves, so Spring never
creates groups. It has no users, so nobody can join without a pass from Spring. `autokick` sends
everyone out of a call that Spring, its only operator, isn't in, so nobody stays in a call the
safety rules can't see. A Spring restart drops the calls in progress, and their pages offer Rejoin:

```json
{
    "auto-subgroups": true,
    "autokick": true,
    "authKeys": [
        {"kty": "oct", "alg": "HS256", "k": "<the key from step 2>"}
    ]
}
```

Galène serves HTTPS itself. Put the TLS certificate in `data/cert.pem` and its key in
`data/key.pem` (for example from Let's Encrypt, renewed monthly). Run it as its own user, with
systemd or similar, from the directory that holds those files. Port 443 gets through school
networks best; a user other than root needs permission to use it (in systemd,
`AmbientCapabilities=CAP_NET_BIND_SERVICE`):

```bash
ulimit -n 65536
./galene -http :443
```

Ports to open: 443/TCP (the page and the WebSocket), 1194/TCP and UDP (Galène's built-in relay,
which gets video through school networks), and UDP for media. Galène picks the media ports itself;
`-udp-range 40000-49999` keeps them to one range for the firewall. Galène assumes the server has a
public address; behind NAT it needs a separate relay (`galene-install.md` in its repository).

## 4. Give Spring the server and the key

In Spring's `.env`:

```text
GALENE_URL=https://galene.opencodingsociety.com
GALENE_KEY=<the key from step 2>
CALLS_MEDIA=galene
```

`GALENE_URL` is where browsers reach Galène, with its port if it isn't 443. Restart Spring. While calls
are on, every boot creates the `call_room`, `call_attendance` and `call_display_claim` tables if they
aren't there.

## 5. Try one call

Open a call from a group on the Pages site in two browsers: one signed in as a teacher, one as a
student. Both should see each other, and Spring's log should show no `Galène refused Spring's pass`
or `connection to Galène ... failed` lines. A refused pass means the key differs between
`groups/ocs.json` and `GALENE_KEY`.

## Settings and their defaults

The defaults are in `application.properties` and again in the fields of `CallsProperties`, so a key
that is missing or misspelt still lands on the safe value (`CallsPropertiesBinderTest` checks that every
documented key binds). Set any of these in `.env` to change it. Calls need none of them: they are on,
on mesh.

The defaults are the safe ones. A student's screen goes on a room display only after they tap Allow,
every time. Pairing classroom TVs is off, and so are media broadcasts (`calls.broadcasts.enabled`), the
student TV station (`calls.broadcasts.station-enabled`), guests (`calls.guests.watch-enabled`, `calls.guests.speakers-enabled`), captions
(`calls.captions.enabled`), the room TV's notes (`calls.notes.enabled`), videos on the room TV
(`calls.video.enabled`), a room device (`calls.room-device.enabled`) and the student lap screen
(`calls.watch.students-allowed`). Team events stay visible to anyone signed in
(`calendar.team-events-visible-to=SIGNED_IN`), and an event's room lets people in at any time
(`calls.events.enforce-windows=false`). Video of shared screens on a classroom TV, and media
broadcasts, need `calls.media=galene`; under mesh the TV still shows the room's state.

| Setting | Default | What it changes |
|---|---|---|
| `calls.enabled` (`CALLS_ENABLED`) | `true` | Off: every `/api/calls` route answers 404 `calls_disabled` and no table is made. |
| `calls.media` (`CALLS_MEDIA`) | `mesh` | What carries the video. `mesh`: browsers send it to each other, no other server. `galene`: a Galène server, for bigger calls, TV video and media broadcasts. |
| `calls.mesh.ice-urls` (`CALLS_ICE_URLS`) | Google's two STUN servers | How mesh browsers find a way to each other. Add a `turn:` url for networks that block direct connections. |
| `calls.mesh.turn-username`, `calls.mesh.turn-credential` | empty | The TURN server's login, sent only with a pass into a mesh call and never in the settings answers. |
| `calls.mesh.max-people` | `8` | The most people in a mesh call; the next one gets 403 `ROOM_FULL`. |
| `calls.mesh.heartbeat-seconds` | `10` | How often a mesh page says it is still there. |
| `calls.galene.url` (`GALENE_URL`) | empty | Where browsers reach Galène. Empty: a pass request answers 503. |
| `calls.galene.key` (`GALENE_KEY`) | empty | The key Spring signs passes with, the same one as in `groups/ocs.json`. |
| `GALENE_TURN` | none | Galène's relay, `<public IP>:1194`. Read by Galène's container, not by Spring. |
| `calls.galene.group` | `ocs` | Galène's group that holds every call. |
| `calls.allowed-origins` | the Pages sites and local ports | Pages that may call `/api/calls`. |
| `calls.purposes` | `meeting,standup,board` | What a call can be for; `board` is a capstone team's call with its mentor. |
| `calls.token-ttl-seconds` | `60` | How long a pass works for joining. |
| `calls.attendance-days` | `30` | Days attendance is kept before it is deleted at night. A call's record in its chat stays. |
| `calls.policy.supervisor-roles` | `ROLE_TEACHER,ROLE_ADMIN` | Who supervises, and may join any call. |
| `calls.policy.supervised-roles` | `ROLE_MENTOR,ROLE_CALL_GUEST` | Adults who need a supervisor in the call with students. A guest speaker (`ROLE_CALL_GUEST`) is supervised even if it is left out. |
| `calls.policy.minor-roles` | `ROLE_STUDENT` | Students. |
| `calls.policy.moderator-roles` | `ROLE_TEACHER,ROLE_ADMIN` | Who may pause, remove, end, show a screen on the display and pair a TV. |
| `calls.policy.supervisor-grace-seconds` | `0` | How long a mentor stays after the last teacher leaves. |
| `calls.policy.one-adult-one-minor` | `ALLOW_AND_LIST` | `REQUIRE_SECOND_ADULT` makes one adult alone with one student wait. |
| `calls.display.consent` | `ASK_FIRST` | The only value: a student taps Allow every time their screen is shown. |
| `calls.display.max-shown` | `4` | The most screens on a room display at once. |
| `calls.display.pairing-enabled` | `false` | Classroom TVs paired with a code, with nobody signed in on the TV ([calls-screens.md](calls-screens.md)). Off: every `/api/calls/displays` route answers 404 `pairing_disabled`. |
| `calls.display.code-minutes` | `10` | How long a TV's code can be typed. |
| `calls.display.claim-hours` | `12` | The longest a pairing lasts; Spring refuses to start with more than 12. It also ends at the night's clean-up, 03:30. |
| `calls.display.keep-paired-options` | `TODAY` | How long a teacher may keep a TV paired; `TODAY` is the only choice. |
| `calls.display.open-codes-per-address` | `20` | Codes one address may ask for in a code's life. |
| `calls.display.open-codes-max` | `500` | Codes waiting at once, from everywhere. |
| `calls.watch.students-allowed` | `false` | Whether students may watch the room TV's shown screens on their own laptops once a teacher opens the lap screen ([calls-lap-screen.md](calls-lap-screen.md)); staff always may. Galène only. |
| `calls.watch.max-per-room` | `60` | The most laptops watching one room's lap screen; the next gets 409 `WATCH_FULL`. |
| `calls.room-device.enabled` | `false` | Whether a paired room TV's camera and mic may join its room's call as the room ([calls-room-device.md](calls-room-device.md)). Each TV stays off until the teacher who paired it turns it on. |
| `calls.feed.min-poll-seconds` | `5` | How often a paired TV asks for its feed (plus up to half a second). |
| `calls.displays.pass-poll-seconds` | `2` | How often a TV may ask for its pass, so pairing shows within two seconds. |
| `calls.broadcasts.enabled` | `false` | Broadcasts: the console at `/calls/broadcasts/`, its Calls home card and the TVs' takeover ([calls-broadcasts.md](calls-broadcasts.md)). Off: every `/api/calls/broadcasts` route answers 404 `BROADCASTS_OFF`. A broadcast goes only to paired screens, so pairing must be on too. |
| `calls.broadcasts.station-enabled` | `false` | The student TV station: students ask for a segment from their group's call, and nothing goes on until a teacher approves it. Needs `calls.broadcasts.enabled`. |
| `calls.broadcasts.max-live` | `4` | The most broadcasts on air at once at the school; the next one gets 409 `TOO_MANY_BROADCASTS`. |
| `calls.broadcasts.max-minutes` | `60` | A teacher's broadcast ends on its own after this long. |
| `calls.broadcasts.station-max-minutes` | `10` | The longest segment a student can ask for. |
| `calls.broadcasts.ingest-group` | empty | The Galène group an encoder (OBS) sends to over WHIP, the same name as Galène's `GALENE_INGEST_GROUP`. Empty: the Encoder source is off (409 `INGEST_OFF`). |
| `calls.broadcasts.title-length`, `calls.broadcasts.card-length` | `40`, `90` | The longest broadcast title and card line, so both read across a room. |
| `calls.broadcasts.source-grace-seconds` | `30` | A screen, camera or encoder broadcast ends this long after its source stops sending. |
| `calls.relay.pointer-per-second` | `4` | Posts one person may make to the relay's pointer channel each second. |
| `calls.relay.code-per-second` | `1` | The same for the code channel. |
| `calls.relay.hand-per-second` | `2` | The same for raised hands. |
| `calls.relay.video-per-second` | `2` | Remote presses one person may send for a video on the TV each second; more is 429 `SLOW_DOWN` ([calls-video.md](calls-video.md)). |
| `calls.captions.enabled` | `false` | Whether a moderator may turn captions on in a Galène call ([calls-captions.md](calls-captions.md)). Off: every captions route answers 404 `CAPTIONS_OFF`. |
| `calls.captions.bot-key` (`CALLS_CAPTIONS_BOT_KEY`) | empty | The caption service's own key, sent in `X-Caption-Bot-Key`; set it in the environment, never in a file. Empty: the bot's two routes answer 404 `CAPTIONS_OFF`. |
| `calls.captions.languages` | `en` | The languages a moderator may pick. |
| `calls.pointer.per-second` | `20` | Pointer frames a page sends on the call's own fast channel ([calls-video.md](calls-video.md)). |
| `calls.pointer.ink-seconds` | `4` | How long a stroke stays after the pen lifts. |
| `calls.pointer.ink-max-strokes` | `24` | Strokes kept on one shared screen; the oldest goes first. |
| `calls.code.max-bytes` | `16384` | The largest code a page may share; more is 413 `TOO_LARGE`. |
| `calls.notes.enabled` | `false` | Whether a moderator may have the room TV take notes ([calls-room-notes.md](calls-room-notes.md)). Off: 404 `NOTES_OFF`. |
| `calls.notes.retention-days` | `14` | How long a saved record is kept; the night's purge (03:45 school time) removes older ones. |
| `calls.notes.max-stills` | `40` | The most stills one record holds; more is 413 `TOO_MANY_STILLS`. |
| `calls.notes.still-seconds` | `20` | How often the note-taker's page looks for a changed screen. |
| `calls.wall.max-rooms` | `6` | The most calls one supervision wall shows; more is 400 `WALL_FULL` ([calls-wall.md](calls-wall.md)). |
| `calls.wall.counts-as-supervision` | `false` | Whether a teacher watching from the wall counts as a supervisor in the calls it shows. Off: only a teacher in the call itself does, so the wall never lets a mentor into a students' call. Mort hasn't decided; the default is the safer one. |
| `calls.video.enabled` | `false` | Videos on the room TV ([calls-video.md](calls-video.md)). Off: 404 `VIDEO_OFF`. |
| `calls.video.students` | `false` | Whether the student on stage may start a video too (moderators always may). Off: a student gets 403 `NOT_ALLOWED`; on, a student who isn't on stage gets 403 `NOT_PRESENTER`. |
| `calls.agenda.max-sections` | `8` | The most sections a mentor hour's agenda may have (1-20); more is 400 `BAD_AGENDA` ([calls-mentor-hour.md](calls-mentor-hour.md)). |
| `calls.agenda.max-minutes` | `30` | The most minutes one agenda section may run (1-120). |
| `calls.events.window-lead-minutes` | `10` | How long before an event's window its room opens (0-120) ([calls-events.md](calls-events.md)). An event page saves the window on its room when a teacher opens the page. |
| `calls.events.enforce-windows` | `false` | On: a student's pass into a room outside its saved windows, on a window's day, is 403 `OUTSIDE_WINDOW`. Teachers and admins are never refused, and a room with no window today is not limited. Mort hasn't decided; off keeps rooms as they are. |
| `calls.events.time-source` | `FRONT_MATTER` | Where a window's times come from: the event page's front matter, the only choice. |
| `calls.stage.slot-seconds` | `300` | A stage slot's length when the lineup gives no minutes (60-3600) ([calls-stage.md](calls-stage.md)). |
| `calls.stage.max-lineup` | `40` | The longest run of show (1-100); a longer lineup is 400 `LINEUP_TOO_LONG`. |
| `calls.stage.feedback-audience` | `SIGNED_IN` | Who the feedback QR after a slot is for. `SIGNED_IN`: it opens the presenter's page, where signed-in students comment. `GUESTS`: it opens `/review` on that page for anyone, which needs a teacher to open the Guest Window. Mort hasn't decided; the default is the safer one. |
| `calls.guests.speakers-enabled` | `false` | Moderators may invite a guest speaker to a call with a link ([calls-guests.md](calls-guests.md)). The guest joins only while a teacher is connected. Off: every invite route answers 404 `GUESTS_OFF`. |
| `calls.guests.max-invite-minutes` | `90` | The longest talk one invite is for. |
| `calls.guests.watch-enabled` | `false` | Moderators may make Demo Night door codes, and guests with a code may watch booths' shown screens, silently, only while a teacher is at that booth. Galène only. Off: 404 `GUESTS_OFF`. |
| `calls.guests.max-per-room` | `50` | Guests watching one booth at once; the next gets 409 `WATCH_FULL`. |
| `calls.guests.code-hours` | `4` | The longest a door code lasts. |
| `calls.quiz.poll-ms` | `1500` | How often a phone asks for the class quiz ([calls-quiz.md](calls-quiz.md)); it waits longer while Spring is busy. The quiz needs no switch: it runs only in a class's call, for its moderators. |
| `calls.quiz.max-questions` | `30` | The most questions in a quiz set. |
| `calls.quiz.max-seconds` | `120` | The longest a question stays open. |
| `mentor-hours.min-minutes` | `5` | The fewest minutes a mentor must be in a call while a teacher is connected for the call to count as a mentor hour (a pending row a teacher approves on `/calls/mentor-hours/`) ([mentor-hours.md](mentor-hours.md)). |
| `calls.mentors.visit-minutes` | `20` | How long a help-line Visit lets a mentor into the team's call. The teacher rule still holds: the mentor waits in the lobby until a teacher is in ([help-line.md](help-line.md)). |
| `calls.mentors.max-visits` | `1` | Visits one mentor may have open at once; more is 409 `TOO_MANY_VISITS`. |
| `calls.advice.max-commits` | `50` | The latest commits one advice refresh reads (at most 100) ([advice-receipts.md](advice-receipts.md)). |
| `calls.github.enabled` | `true` | One switch for every GitHub feature ([github.md](github.md)). Off: Spring asks GitHub nothing, pages hide their GitHub parts and GitHub routes answer 404 `GITHUB_OFF`. |
| `calls.github.cache-minutes` | `10` | How long an answer from GitHub is used before GitHub is asked again, with its ETag; a background read (a watcher looking for changes) always asks again. Answers stay in Spring's memory only. |
| `calls.github.immutable-hours` | `24` | How long a commit or a file read at a whole sha is kept. |
| `calls.github.cache-entries` | `2000` | The most answers kept; the least recently used go first. A restart forgets them all. |
| `calls.github.max-answer-kb` | `1024` | The biggest answer read; a bigger one is 502 `GITHUB_TOO_LARGE`. |
| `calls.github.per-hour-without-token` | `50` | Requests the whole server makes to GitHub in any hour without a token (GitHub allows 60). The next read is 503 `GITHUB_BUSY` with `Retry-After`. |
| `calls.github.floor` | `5` | Requests GitHub must have left for a read a person is waiting for. |
| `calls.github.background-floor` | `300` | Requests GitHub must have left for a background read, so people asking and AI grading keep room. |
| `calls.github.background-without-token` | `false` | Lets background reads (live ship moments) run without a token, from the same 50. |
| `calls.github.brief-max-days` | `30` | The longest a team's brief (the lobby's Previously on, the Repo tab) reaches back, in days (1-90). This key and the next three bind to `GitHubBriefProperties`, with the defaults in its fields, and stay out of `application.properties` ([github-loop.md](github-loop.md)). |
| `calls.github.review-days` | `3` | Days a pull request stays open before the brief lists it as waiting for review (0-60). |
| `calls.github.review-label` | `mentor-review` | The label that puts a team's pull request on its mentors' Waiting on you, beside the ones that ask someone for a review (up to 50 characters, no comma). |
| `calls.github.radar-minutes` | `10` | Minutes between the mentor lounge's background reads of Waiting on you (1-240). They run only while background reads may run (a token or `calls.github.background-without-token`, and `calls.github.background-floor` left). |
| `calls.github.person-per-minute` | `20` | GitHub file and pull request reads one person may ask for in a minute; past it 429 `SLOW_DOWN` with `Retry-After` ([code-together.md](code-together.md)). |
| `calls.github.file-max-kb` | `256` | The biggest file Code by link reads; a bigger one is 422 `GITHUB_FILE_TOO_BIG` with Open on GitHub. |
| `calls.github.file-window-lines` | `300` | The most lines of a file Code by link sends, around the lines the link chose. |
| `calls.github.pr-max-files` | `40` | The most files a pull request walkthrough shows; the rest are counted as `moreFiles`. |
| `calls.github.patch-max-kb` | `64` | Where one file's patch is cut, at a line's end, with `truncated: true`. |
| `calls.walk.min-interval-ms` | `300` | How often the presenter's place in a walkthrough may move; faster is 429 `SLOW_DOWN`. |
| `calls.sites.enabled` | `true` | Our site on the TV. Off: the panel hides and its routes answer 404 `SITE_OFF`. |
| `calls.sites.students` | `false` | Lets students put a site on the room TV too; teachers, moderators and the presenter on stage always may. Mort hasn't decided it, so students can't until a school turns it on. |
| `calls.sites.extra-hosts` | blank | More hosts a TV may frame besides one-label `*.github.io` sites and `pages.opencodingsociety.com`, comma-separated, each exactly `host` or `host:port`. Plain `http` only for `localhost` and `127.0.0.1` entries, for test setups. |
| `calls.sites.load-seconds` | `8` | How long a TV waits for a site to load before it keeps the room screen and the call says `SITE_CANT_FRAME`. |
| `calls.board.tv-cards` | `6` | Card titles the room TV shows in each board column ("and 4 more" after them); never assignees or avatars. |
| `calls.pair.minutes` | `7` | One driver's turn in pair mode. |
| `github.api.token` (`GITHUB_API_TOKEN`) | blank | Optional: `GITHUB_API_TOKEN` (already used by AI grading) raises the limit from 50 to 5,000 requests an hour and turns on live ship moments. A fine-grained token with no repository permissions is enough. Sent only in the `Authorization` header, never logged or shown to a page; a token GitHub refuses makes every GitHub read answer `GITHUB_UNREACHABLE` until it is replaced. |
| `calls.github.watch-seconds` | `60` | How often a team's call looks at its repo for ship moments (5-600), at background priority with ETags ([github-showcase.md](github-showcase.md)). Only while `githubShip` is on: the token is set, or `calls.github.background-without-token`. |
| `calls.github.watch-calls` | `10` | The most team calls watched for ship moments at once (1-50); the newest are kept. |
| `calls.github.ship-hold-seconds` | `6` | How long a ship banner stays on a laptop in the call (2-30). |
| `calls.github.ship-row-seconds` | `60` | How long a team's row on its class's TV pulse board says SHIPPED after a merge (10-600). |
| `calls.github.timelapse-pages` | `10` | Pages of 100 commits read for a team's built-in-public timelapse (1-30); past them the counts say they are partial. |
| `calls.github.timelapse-hours` | `6` | How long a team's timelapse is kept before it is read again (1-48). |
| `capstone.ready.stale-days` | `7` | Ready for Night at the Museum: a push older than this fails "pushed lately" (1-60). |
| `capstone.ready.pr-days` | `14` | Ready for Night at the Museum: an open pull request older than this fails (1-90). |
| `capstone.timelapse.since` | blank | The timelapse's first day (`YYYY-MM-DD`). Blank, or later than today: August 1 of the current school year. The class TV's built-in-public slide itself is off until a teacher turns it on for the class on `/capstone/pulse/`; the switch is kept in memory, so a restart turns it off again. Mort hasn't decided a lasting home for TV slides, so this is the safe default. |
| `github.api.base-url` (`GITHUB_API_BASE_URL`) | `https://api.github.com` | Where GitHub is read. A test setup may name a stand-in on this machine (`http://127.0.0.1:<port>` or `http://localhost:<port>`); any other address turns calls' GitHub reads off (AI grading still uses it). |
| `matching.mentor-capacity` | `2` | The most teams match night gives one mentor ([match-night.md](match-night.md)). |
| `matching.max-ranked` | `10` | The most teams or mentors one sheet may rank; more is 400 `TOO_MANY_RANKED`. |
| `capstone.andon.wall-refresh-seconds` | `15` | How often the team pulse wall and a team room's Pulse read the lights again (5-300). `GET /api/andon` hands it to the page as `refreshSeconds` ([andon.md](andon.md)). |
| `capstone.andon.history-days` | `120` | Days of light changes `capstone_andon` keeps for `GET /api/andon/history` (1-3650); older rows go on the next change. |
| `calls.school-timezone` | `America/Los_Angeles` | The clock for the night's clean-up and for "paired today". |
| `calendar.team-events-visible-to` (`CALENDAR_TEAMEVENTSVISIBLETO`) | `SIGNED_IN` | Who sees a team's calendar events. `SIGNED_IN`: everyone signed in, today's calendar. `MEMBERS`: the team's members, teachers and admins, on every `/api/calendar` read ([calendar-team-visibility.md](calendar-team-visibility.md)). Mort hasn't decided (question 5); the default keeps today's calendar. |
| `calls.trusted-proxies` | `127.0.0.1,::1` | The proxies whose `X-Real-IP` Spring believes when it counts requests per address. Add nginx's address if it runs on another host. |
| `security.rate-limit.exempt-paths` | `/api/jokes,/api/calls/displays/feed,/api/calls/displays/pass,/api/calls/relay,/api/calls/guests/mesh/beat,/api/calls/guests/mesh/signal,/api/calls/guests/mesh/state` | Exact paths the site's per-address limit skips. The calls ones have limits of their own, so twenty TVs behind one school address are never refused. Add to the list; never replace it. |

The `calls.broadcasts.*` keys bind to `CallBroadcastSettings`, and the `calls.events.*` keys to `CallEventsProperties`,
with the defaults in their fields. They are not in `application.properties`, and must not be added there:
`CallsPropertiesBinderTest` binds every `calls.*` key in that file strictly to `CallsProperties`, which has no
broadcasts or events part. Set them in `.env` like the rest.

The `calls.guests.*` and `calls.quiz.*` keys bind to `CallGuestProperties` and `CallQuizProperties`, with the
defaults in their fields; like the broadcasts keys they must not be added to `application.properties`. A guest
speaker is never anyone's account and never a moderator, and a door code is hashed, scoped to its rooms, expires and
can be revoked; both need the moderator to tick that media releases are on file (400 `RELEASES_REQUIRED`).
Mort hasn't decided either feature, so both switches stay off until a school turns them on.

Code together's keys bind to their own beans in `mvc/calls/code/` with the defaults in their fields
(`calls.github.person-per-minute` and the file and patch caps to `CallGitHubShareSettings`, `calls.walk.*`,
`calls.sites.*`, `calls.board.*` and `calls.pair.*` to `CallWalkSettings`, `CallSiteSettings`, `CallBoardSettings`
and `CallPairSettings`); like the broadcasts keys they must not be added to `application.properties`
([code-together.md](code-together.md)). A room TV frames a site in a sandboxed frame with no camera or microphone,
only from the hosts above, and only the call's own room TV shows it.

The `calls.github.*` keys bind to `GitHubProperties`, with the defaults in its fields; like the broadcasts keys
they must not be added to `application.properties`. Calls and the capstone tools read only public repos, through
Spring and never from a browser, and need no token: without one the whole server stays within 50 requests an
hour and live ship moments stay off. See [github.md](github.md). The showcase's `calls.github.*` keys bind to
`GitHubShowcaseProperties` and its `capstone.ready.*` and `capstone.timelapse.*` keys to `CapstoneReadyProperties`
and `CapstoneTimelapseProperties`, the same way ([github-showcase.md](github-showcase.md)).

A mentor on a capstone team waits until a teacher joins their call. `calls.policy.supervised-roles` is
the one setting that changes that: without `ROLE_MENTOR` in it, a mentor counts as a student. That is
a choice about students' safety for the school to make, so the default keeps the rule.

## Turning calls off

Set `CALLS_ENABLED=false` in `.env` and restart Spring: every `/api/calls` route answers 404 and
nothing runs. The tables stay and are unused; drop them with `DROP TABLE call_room`,
`DROP TABLE call_attendance` and `DROP TABLE call_display_claim` if calls are removed for good.

## Local development

Build Galène as in step 1, then, next to the binary, make a key as in step 2 and these two files,
with the key in place of `<key>`:

```bash
mkdir -p data groups
echo '{"allowOrigin": ["http://localhost:4500", "http://127.0.0.1:4500"]}' > data/config.json
echo '{"auto-subgroups": true, "autokick": true, "authKeys": [{"kty": "oct", "alg": "HS256", "k": "<key>"}]}' > groups/ocs.json
chmod 600 groups/ocs.json
```

Run it on plain HTTP, on this computer only, without the relay:

```bash
./galene -insecure -http 127.0.0.1:8443 -turn ""
```

Then set `GALENE_URL=http://127.0.0.1:8443`, `GALENE_KEY=<key>` and `CALLS_MEDIA=galene` in
Spring's `.env`.
