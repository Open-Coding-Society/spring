# Open Coding Society Spring

## Introduction

Founded and maintained by John Mortensen, Open Coding Society's Spring project supports students as they progress from learning object-oriented programming in Java to building integrated, data-driven applications.

This repository is both a starter for student projects and a codebase to learn from. Students can use it as a template, adapt its components to new problems, and contribute improvements back to Open Coding Society.

The goal is not simply to learn a framework. It is to develop the engineering judgment needed to understand, build, test, and maintain software systems.

> **2026-2027 focus:** Supporting nonprofits and incubator businesses. [See the December 2026 highlights](#dec-2026).

## Table of Contents

1. [Introduction](#introduction)
2. [Features and Capabilities](#features-and-capabilities)
3. [Getting Started](#getting-started)
4. [Project Anatomy](#project-anatomy)
5. [Testing and Development](#testing-and-development): [HTTP walkthroughs](#http-requests-in-vs-code), [automated checks](#automated-checks)
6. [API Reference](#api-reference)
7. [Database Management](#database-management-workflow-with-scripts): [schema upgrades](#schema-upgrades), [rebuilds](#rebuilding-the-database)
8. [Deployment](#deployment)
9. [Contributing and Security](#contributing-and-security)
10. [Learning Resources](#learning-resources)
11. [Project History](#project-history)

## Features and Capabilities

### Backend primary purpose

The Spring Boot backend stores and retrieves data through [REST APIs](#api-reference), secures access with JWT cookies and supports both SQLite and MySQL. SQLite is also used for local development and deployment verification.

- **[Direct Messages (DMs)](#direct-messages):** Hold private conversations, get notified of replies and connect with a classmate through the lesson Help Desk.
- **[Web-to-terminal pairing](#web-to-terminal-pairing):** Toolchain Trail connects a student's browser to their local terminal so they can see which setup steps passed and what to fix next.
- **Classroom tools:** Publish announcements, manage the class calendar and track lesson requirements.
- **Assignments and grading:** Collect submissions, combine AI and manual grading, and handle revisions and reviews.
- **Group collaboration:** Organize groups, share files, chat and make video calls.
- **UI Builder:** Create, share and publish pages.

### Backend UI purpose

The backend UI supports administrative tasks such as resetting passwords, managing database records (CRUD), backing up data and restoring it.

- Thymeleaf UI should be visual and practical
- Home page is organized with Bootstrap menu and cards
- Most menus and operations are dedicated to Tables
- Some sample menus exist to reference basic capability

### Runtime links

- [Backend UI](https://spring.opencodingsociety.com/): Sign in with the account configured in `.env` to manage and restore data.
- [Jokes endpoint](https://spring.opencodingsociety.com/api/jokes/): Check that the deployed API responds.
- [JWT login](https://pages.opencodingsociety.com/login): Sign in, visit a protected page such as Groups, then review the browser cookies.

## Getting Started

### Prerequisites and build commands

Use Java 21 or later with VS Code.

- Install Java 21: **macOS** `brew install --cask temurin@21` | **Linux** `sudo apt install openjdk-21-jdk`
- Clone the project and open it in VS Code.
- Before starting Spring for the first time, [configure the environment](#configuration-requirements) and [initialize the local database](#first-run-on-a-fresh-checkout).

**Build Commands:**
```bash
./mvnw clean compile    # Build
./mvnw test            # Test  
./mvnw spring-boot:run # Run
```

### IDE management

- Install the Extension Pack for Java from the Marketplace and restart VS Code if needed.
- Review `.gitignore` to see which build outputs stay local. Running the project creates `target/` for compiled Java bytecode and resources.
- Review [pom.xml](pom.xml) for Maven dependencies, much as you would review `requirements.txt` in Python.

### Configuration Requirements

- Create custom `.env` file to setup default user passwords to satisfy code in Person.java.  Students of OCS should leave users as default until competency is obtained.
- The default password for seed users and password resets comes from `application.properties`. Set `DEFAULT_PASSWORD` in `.env` to override it. It must meet the password rule (8+ characters, uppercase, lowercase, number, symbol).

```text
person.default-password=${DEFAULT_PASSWORD:DefaultPassword123!}
```

- Video calls are off by default (`calls.enabled=false`), so a server without a Galène server is unchanged. To turn them on, set `GALENE_URL`, `GALENE_KEY` and `GALENE_TURN` and `calls.enabled=true` in `.env`. Open `calls-deployment.md` for the steps and every calls setting with its default.

```text
calls.enabled=false
calls.galene.url=${GALENE_URL:}
calls.galene.key=${GALENE_KEY:}
```

- Modify `application.properties` ports to be unique for your indivdual project.

```text
server.port=8585
socket.port=8589
```

### .env files

The `.env` file provides local environment-specific configuration that overrides `application.properties`. This file is excluded from git (via `.gitignore`) to prevent committing sensitive credentials and local settings.

**How it works:**
- Spring Boot loads `application.properties` first (production defaults)
- Then imports `.env` which overrides those values
- Properties in `.env` take precedence over `application.properties`

**Example .env setup for local development:**

Supply credentials for the features you use; they are not all required to start Spring.
See [AI service keys](#ai-service-keys) to enable AI providers.

```bash
# Default password for seed users and resets (overrides person.default-password)
DEFAULT_PASSWORD=123Qwerty!

# Admin user defaults
ADMIN_NAME=Thomas Edison
ADMIN_UID=toby
ADMIN_EMAIL=toby@example.com
ADMIN_SID=0000001
ADMIN_PASSWORD=123Toby!
ADMIN_PFP=/images/toby.png

# Teacher user defaults
TEACHER_NAME=Nikola Tesla
TEACHER_UID=niko
TEACHER_EMAIL=niko@example.com
TEACHER_SID=0000002
TEACHER_PASSWORD=123Niko!
TEACHER_PFP=/images/niko.png

# Default user for testing 
USER_NAME=Grace Hopper
USER_UID=hop
USER_EMAIL=hop@example.com
USER_SID=0000003
USER_PASSWORD=123Grace!
USER_PFP=/images/hop.png

# Convience user defaults
MY_NAME=John Mortensen
MY_UID=jm1021
MY_SID=0000004
MY_EMAIL=jmort1021@gmail.com

# JWT Cookie Settings - Local Development (HTTP)
# These override the production defaults in application.properties
jwt.cookie.secure=false
jwt.cookie.same-site=Lax

# Pages bot (optional overrides)
# PAGES_BOT_UID=pages-bot
# PAGES_BOT_EMAIL=pages-bot@example.com

# AI provider keys: uncomment and replace the placeholders only for providers you use
AI_HOUSE_API_KEY=your-house-api-key-here
GEMINI_API_KEY=your-gemini-api-key-here
GROQ_API_KEY=your-groq-api-key-here
# Only needed to encrypt keys saved through Profile or the admin UI
AI_KEY_ENCRYPTION_KEY=your-base64-encoded-32-byte-key

# Keys/Tokens (required only for the corresponding features)
# GitHub Reference Points
GITHUB_API_TOKEN=your-github-token-here
# Set only to change the default GitHub API (github.api.base-url in application.properties)
# GITHUB_API_BASE_URL=your-github-api-base-url
GIST_TOKEN=your-github-gist-token-here
GIST_TOKEN_ENCRYPTION_KEY=your-encryption-token
# Pages bot password (optional). It follows the same rule as the passwords above, or Spring does not start.
# PAGES_BOT_PASSWORD=

# Email Configuration (optional - overrides application.properties)
# spring.mail.username=your-email@gmail.com
# spring.mail.password=your-app-password

# S3 Bucket Defaults
# buket name can be in application.properties, and commented out value here shows opportunity for override
AWS_BUCKET_NAME=my-bucket
AWS_ACCESS_KEY_ID=local-access-key
AWS_SECRET_ACCESS_KEY=local-secret-key-change-me
# region can be in application.properties, and commented out value here shows opportunity for override
AWS_REGION=us-east-2
# To test S3 on your own computer, open local-s3.md, then uncomment this. Blank means AWS.
# AWS_S3_ENDPOINT=http://localhost:9000

# Web Push (optional): phone notifications for direct messages. Without these the
# "Notify my phone" button on /dm stays hidden. Generate: python3 scripts/push_vapid_keys.py
PUSH_VAPID_PUBLIC_KEY=
PUSH_VAPID_PRIVATE_KEY=
# The PUSH subject mailto should be in application properties to avoid errors, override can be shown here and commented out
PUSH_VAPID_SUBJECT=mailto:admin@opencodingsociety.com

# Jarvis (optional), the classroom voice assistant: the key it sends to read the class's day.
# Use the JARVIS_API_KEY in Flask's .env. Without it GET /api/jarvis/schedule answers 401.
# JARVIS_API_KEY=

# Video calls (optional), on a Galène server (MIT). Calls are off without these.
# Setup: open calls-deployment.md for more information. Make the key with:
#   openssl rand -base64 32 | tr '+/' '-_' | tr -d '='
# GALENE_URL=https://galene.opencodingsociety.com
# GALENE_KEY=
# GALENE_TURN=<public IP>:1194
# calls.enabled=true
```

The legacy `GAMIFY_API_URL` and `GAMIFY_API_KEY` names are not consumed by the current
Spring implementation and are not required.

**Important:** Never commit the `.env` file to git. It contains sensitive credentials and local-only settings.
For deployed servers, see [Production configuration](#production-configuration).

### First run on a fresh checkout

A new local database is empty, and the app does not create most tables itself (`ddl-auto=none`). Without this step startup fails with `Application run failed` and `no such table: person`.

1. Create the `.env` file (see [Configuration Requirements](#configuration-requirements) and [.env files](#env-files)).
2. Make sure the app is not running. `init` refuses to run while port 8585 is in use.
3. Run `python3 scripts/db_migrate.py status` and confirm it says `Mode: SQLITE` and a path under `volumes/`.
4. Run `python3 scripts/db_migrate.py init` and answer `y`. This resets only your local SQLite file.
5. Start the app with `./mvnw spring-boot:run`.

### Run Project

- In VS Code, select **Run** in [Main.java](src/main/java/com/open/spring/Main.java) to build and launch Spring Boot.
  - If you do not see `Run | Debug`, install the **Java Extension Pack** (Microsoft) and **Spring Boot Extension Pack** (VMware).
  - If the project does not load, press `Ctrl+Shift+P` and select **Java: Reload Projects**.
- Browse to http://127.0.0.1:8585/ and sign in as the admin (`toby`) with `ADMIN_PASSWORD` to examine the menus and data.
- Try the Jokes API: http://127.0.0.1:8585/api/jokes/

### AI service keys

AI-powered services are optional. To enable them, add one or more provider keys to the
[`.env` file](#env-files) for local development or to the Spring server's environment
when deployed:

| Provider | Environment key |
| --- | --- |
| OCS Intelligence | `AI_HOUSE_API_KEY` |
| Gemini | `GEMINI_API_KEY` |
| Groq | `GROQ_API_KEY` |

Only configure the providers you intend to use. Restart Spring or redeploy after changing
keys. Provider endpoints and model defaults are maintained in
[application.properties](src/main/resources/application.properties); no model or endpoint
overrides are needed just to enable a provider.

Users may also save personal provider keys in their profile. To encrypt keys saved through
the application, configure `AI_KEY_ENCRYPTION_KEY` once and preserve it across restarts
and deployments. It is not required for provider keys supplied through the environment.
Open `personal-ai-keys.md` for more information on personal key setup.

## Project Anatomy

The project connects classroom concepts—including classes, objects, encapsulation, and data structures—to the architecture of working applications. Students can examine how controllers, services, persistence layers, and application models fit together, then use those patterns in their own projects.

### Files and Directories in this Project

**Key Files:** [Java source](src/main/java/) | [Templates](src/main/resources/templates/) | [application.properties](src/main/resources/application.properties)

The [announcements package](src/main/java/com/open/spring/mvc/announcement/) is a compact example of a REST controller, service, entity, JPA repository and table initializer working together.

### Person MVC

![Class Diagram](https://github.com/user-attachments/assets/26219a16-e3dc-45e3-af1c-466763957dce)

- Basically there is a rough MVCframework.
- The webpages act as the view. These pages can view details about the users, and request the controller to change details about them
- The controller is mainly "personViewController" for the backend, but other controllers include "personApiController" for the front end.
- Techincally the image is wrong, "personDetailsService" is a controller. It is used by other controllers to change the database, so it seemed more accurate to call it a part of the model, rather than a controller.
- The person.java is the pojo (object) that is used for the database schema.

### Direct Messages

The Messages page and notification bell share the [Direct Messages backend](src/main/java/com/open/spring/mvc/directmessages/).
Unlike class or group chat, a DM is visible only to the participants in that conversation.
They can exchange text and images, search their conversations, react to messages and see typing and read indicators.
The bell shows unread counts, and users can opt in to phone notifications.

The **Help Desk** uses DMs for peer instruction. A student asks a question about a specific lesson or assignment.
When a classmate volunteers, Spring opens or reuses a private conversation between the two students.
They can work through the question there and mark the request resolved.

### CS Pathway and Toolchain Trail

#### Web-to-terminal pairing

1. The student starts Toolchain Trail in a browser and enters a one-time code in the local terminal agent. One pairing covers multiple stations.
2. With the student's approval, the agent runs predefined checks for the current station. For example, the editor station checks whether the terminal can report the installed editor's version.
3. Spring evaluates the results and records progress for the session. The browser shows which checks passed and why others failed. The agent can recheck a failed step as the student fixes it.

The agent does not record keystrokes or shell history. The teacher dashboard shows CS Pathway scores and submitted setup reports, separate from the live station checks.

The Java implementation for CS Pathway is now together in `src/main/java/com/open/spring/mvc/toolchain/`. The interactive Toolchain Trail agent/session flow is the current integrated station-check implementation. A separate text-report upload and AI-review flow is still present in the code; confirm whether students still use it before removing it. Existing `/api/cs-pathway` and `/api/toolchain` routes are preserved even though the Java package and class names are now unified.

## Testing and Development

### HTTP requests in VS Code

Use the **REST Client** VS Code extension and select the `local` or `deployed` environment.
Configure `baseUrl`, `adminUid`, and `adminPassword` under `rest-client.environmentVariables` in `.vscode/settings.json`. The `.vscode/` directory is Git-ignored; keep passwords and other secrets there locally, never in an `.http` file or commit.

Start with [api/announcement.http](api/announcement.http) locally. Send each request in order to sign in, create an announcement, read it, edit it and delete it. The [API Reference](#api-reference) links to more walkthroughs.

#### Testing Toolchain REST endpoints

- [api/toolchain.http](api/toolchain.http) follows a browser session through pairing, a station check, the agent's results and the status the browser reads.
- [api/cspathway.http](api/cspathway.http) tests the existing `/api/cs-pathway/...` compatibility routes for setup reports, Station Helper chat and scores.

Authenticate first for requests that require the signed-in game/student. The Toolchain agent example submits deliberately failing sample evidence unless replaced with actual local results. Treat returned pairing codes and agent tokens as credentials. Test only systems and accounts you are authorized to use.

### Testing Grade FRQs API with Postman

#### Step 1: Authenticate

**POST** `http://127.0.0.1:8585/authenticate`

**Headers:** `Content-Type: application/json`

**Body:** Use the admin credentials from your local `.env`.
```json
{
  "uid": "toby",
  "password": "<ADMIN_PASSWORD>"
}
```

**Action:** Send request → Copy `jwt_java_spring` token from Cookies tab

#### Step 2: Grade FRQs

**POST** `http://127.0.0.1:8585/api/grade-frqs`

**Headers:** `Cookie: jwt_java_spring=YOUR_TOKEN_HERE`

**Action:** Send request

### Local S3 Development

Group chat, shared files and handed-in files can be tested without AWS, using RustFS in Docker. Open `local-s3.md` for the steps: starting it, the `.env` lines, checking that a message was stored, and cleaning up.

### Automated checks

Run `./mvnw test` from the project root to run the [Java tests](src/test/java/).
For a focused example, run `./mvnw test -Dtest=AnnouncementServiceTest`.

- Direct Messages and Help Desk: `./mvnw test -Dtest='DirectMessage*Test,HelpDesk*Test'`
- Pairing and station checks: `./mvnw test -Dtest='ToolchainSessionServiceTest,ToolchainStationRulesTest'`

## API Reference

These are representative requests. See the HTTP walkthroughs or [architecture guides](#architecture-guides) for each feature's setup and routes.

| Feature | Example request | Walkthrough or guide |
| --- | --- | --- |
| Sign in and manage accounts | `POST /authenticate` | [Person](api/person.http) |
| Direct Messages | `GET /api/dm/conversations` | `direct-message-architecture.md` |
| Lesson Help Desk | `GET /api/help-desk/requests` | `help-desk-architecture.md` |
| Announcements | `GET /api/announcements` | [Announcements](api/announcement.http) |
| Calendar | `GET /api/calendar/events/range` | [Calendar](api/calendar.http) |
| Groups and chat | `GET /api/groups` | [Groups](api/groups.http) |
| Video calls | `POST /api/calls` | [Calls](api/calls.http) |
| Grading and reviews | `GET /api/submissions/{id}/grading-history` | [Grading](api/grading.http) |
| Submission similarity | `GET /api/assignments/{id}/similarity` | [Similarity](api/similarity.http) |
| Lesson feedback | `GET /api/lesson-feedback/{id}/summary` | [Feedback](api/lessonfeedback.http) |
| Lesson requirements | `GET /api/lesson-requirements` | [Requirements](api/lessonrequirements.http) |
| CS Pathway | `GET /api/cs-pathway/scores` | [Scores and help](api/cspathway.http) |
| Toolchain Trail | `POST /api/toolchain/sessions` | [Sessions](api/toolchain.http), [roles](api/toolchain-roles.http) |
| Web-to-terminal pairing | `POST /api/toolchain/pair` | [Pairing and station checks](api/toolchain.http) |
| UI Builder | `GET /api/ui-builder/published` | [Pages](api/ui-builder.http) |
| GameBuilder | `POST /api/gamebuilder/chat` | [Build Helper](api/gamebuilder.http) |

## Database Management Workflow with Scripts

### Schema upgrades

> **Which database am I on?** `application.properties` defaults to
> `jdbc:sqlite:volumes/sqlite.db` and only switches to MySQL when `DB_URL` is set. If
> `DB_URL` is commented out in `.env`, the deployment is running on that **local SQLite
> file**, and that file — not RDS — holds the live data. Always run
> `python3 scripts/db_migrate.py status` first; every command follows the same detection,
> so `backup`, `init` and `restore` all act on whichever database the app itself uses.

Use [SQLite deployment](#sqlite-deployment-current-state) for the current setup.
The [MySQL rebuild procedure](#rebuilding-the-database) applies once `DB_URL` is set and RDS becomes the live database again.

### Rebuilding the database

Note: the MySQL procedure assumes production is on RDS. Be sure all PRs are merged, pulled
and tested before you touch production either way.

0. Set `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` in `.env` (pointing at production RDS) and
   create a venv with `mysql-connector-python` installed. `mysqldump` must be on PATH.

   Confirm what you are pointed at, and that the schema translation is sound:
   > python3 scripts/db_migrate.py status
   > python3 scripts/db_migrate.py check

1. Pull production into a local SQLite backup. This records production's exact MySQL DDL
   and row counts alongside the data, and **exits non-zero if any table or row is missing**.
   > python3 scripts/db_migrate.py backup

   The backup lands in `volumes/backups/mysql_backup_<timestamp>.db`. Do not proceed if
   this command fails -- an incomplete backup is not a valid migration source.

2. Point your local app at that backup (or at `volumes/sqlite.db`) and TEST TEST TEST.
   Make sure the new code works with real production data.

3. Verify the new schema builds cleanly on a scratch MySQL database first, if you have one.

4. On production (cockpit, `open/spring`):
   - Take spring down: `docker compose down`
   - Update code: `git pull`
   - Rebuild the schema with Hibernate (native MySQL DDL, no cross-dialect translation):
     `python3 scripts/db_migrate.py init`

5. Load your data on top of the new schema:
   > python3 scripts/db_migrate.py restore --keep-target-schema --backup-file volumes/backups/mysql_backup_<timestamp>.db

   This takes a `mysqldump` rollback point before touching anything, loads only the columns
   the old and new schemas share (reporting added/dropped columns), and re-counts every
   table afterwards. It exits non-zero if MySQL does not match the backup.

6. Bring spring up: `docker compose up -d --build`

#### Restoring production exactly as it was (rollback)

`mysqlrestore.py` without `--keep-target-schema` rebuilds each table from the MySQL DDL
recorded in the backup -- types, indexes, UNIQUE keys and foreign keys included -- so it
reproduces the source database rather than approximating it:

> python3 scripts/db_migrate.py restore --backup-file volumes/backups/mysql_backup_<timestamp>.db

The `mysqldump` safety dump taken before any destructive run is the faster rollback:

> mysql -h <host> -P <port> -u <user> -p <database> < volumes/backups/predrop_<db>_<timestamp>.sql

#### Notes on what the scripts guarantee

- **All tables, including Hibernate Envers audit tables** (`HT_*`, `HTE_*`) and the
  Hibernate id-allocation tables (`*_seq`). The app runs with
  `spring.jpa.hibernate.ddl-auto=none`, so Hibernate will *not* recreate anything that
  gets dropped -- losing `*_seq` would restart id allocation at 1 and collide with
  existing rows, and losing `HTE_*` breaks every write to an audited entity.
- **Row-count reconciliation** on both directions. Any shortfall is a non-zero exit,
  never a printed warning.
- Older backups that predate the recorded-DDL format still restore, via a fallback that
  derives types from SQLite. That path is lossy and the script says so loudly; prefer
  `--keep-target-schema`.

### How the scripts fit together

`db_migrate.py` is the only entry point you need:

| Command | What it does |
| --- | --- |
| `status` | Prints the configured target and what is currently in it |
| `check` | Round-trips the schema through both translators and fails if they disagree |
| `backup` | Verified backup of the live database (MySQL or SQLite) |
| `init` | Rebuilds the schema on the target with Hibernate |
| `restore` | Loads a backup back into the target |

Underneath, `mysqlbackup.py` / `mysqlrestore.py` (MySQL) and `sqlite_migrate.py` (SQLite)
hold the backup and restore implementations and can be run directly -- `db_migrate.py` calls straight into them, so
there is one implementation, not two. Everything shared between them (reading `.env`,
parsing `DB_URL`, opening connections, the backup metadata table name) lives in
`mysql_common.py`, so the two scripts cannot disagree about which database they are
talking to.

**Why `check` exists.** The MySQL-to-SQLite and SQLite-to-MySQL type maps are inverse
functions living in two different files. Nothing structural forces them to stay inverse,
and when they drifted the round trip quietly turned every `VARCHAR` and `DATETIME` column
into `LONGTEXT`. `check` runs every table in `schema_full.txt` through both directions and
fails on any degradation. It needs no database and no driver, so it is safe to run
anywhere, including CI. Run it after any change to either map.

`schema_full.txt` is a point-in-time snapshot, so it goes stale as entities are added.
It is fixture data for `check` and nothing else — no part of the application reads it.
To check against the schema that actually exists right now:

> python3 scripts/db_migrate.py check --live

### Removed scripts

`db_prod2local.py`, `db_local2prod.py`, `db_mysql2local.py`, `db_local2mysql.py` and
`db_prod_to_mysql.py` predated the MySQL migration and have been **deleted**. If you find
one in an old branch or a stale checkout, do not run it. `db_local2mysql.py` in particular
carried its own independent MySQL writer that received none of the schema, safety-dump or
row-count fixes -- running it against production would reintroduce every bug those fixes
addressed. They remain recoverable from git history if you ever need to read them.

The current scripts are: `db_migrate.py` (entry point), `mysql_common.py` (shared config
and connections), `mysqlbackup.py` / `mysqlrestore.py` (MySQL), `sqlite_migrate.py`
(SQLite), `db_init.py` (schema rebuild) and `migration_utils.py` (Spring Boot runner).

These seven migration files are byte-identical to the ones in `spring`. A fix applied to one
repo belongs in the other -- check both before you consider a migration bug closed.

### The full runbook

The step-by-step production procedure -- with the gates, the rollback paths, and the audit
of what was wrong with the old scripts -- lives at
<https://pages.opencodingsociety.com/documentation/migration-runbook>. Read it before your
first migration; this section is the summary.

## Deployment

### Production configuration

- Production uses the secure defaults from `application.properties` (HTTPS settings)
- Supply production credentials through `.env` or the Spring runtime's environment;
  application defaults do not provide AI API keys or personal-key encryption keys.
- Use environment variables on production servers if preferred (e.g., `JWT_COOKIE_SECURE=true`).
  Restart/redeploy Spring after changing configuration; keep the permanent encryption key unchanged.

### SQLite deployment (current state)

With `DB_URL` unset, production data lives in `volumes/sqlite.db`. The sequence is the
same shape as the [MySQL one](#rebuilding-the-database), and `db_migrate.py` picks the SQLite code paths for you:

```bash
python3 scripts/db_migrate.py status              # confirm Mode: SQLITE
python3 scripts/db_migrate.py backup              # must exit 0
docker compose down
git pull
python3 scripts/db_migrate.py init                # fresh schema from the JPA entities
python3 scripts/db_migrate.py restore --backup-file volumes/backups/sqlite_backup_<ts>.db
docker compose up -d --build
```

`backup` uses SQLite's online backup API, not a file copy. The database runs in WAL mode,
so a `cp` of `sqlite.db` can silently miss everything still sitting in the `-wal` file.

`restore` keeps the schema `init` just built and loads only the columns both sides share.
Columns added by your change take their defaults; columns and tables removed by it are
listed explicitly rather than being dropped in silence. `*_seq` tables come across intact,
so Hibernate keeps allocating ids where it left off instead of restarting at 1.

Rolling back is a file copy, because the backup *is* a complete database:

```bash
docker compose down
cp volumes/backups/sqlite_backup_<ts>.db volumes/sqlite.db
rm -f volumes/sqlite.db-wal volumes/sqlite.db-shm
docker compose up -d
```

## Contributing and Security

### Security check on pull requests

Every pull request is scanned for committed keys, unescaped user text, unsafe handlers, vulnerable new dependencies and
open routes. When the check fails, or to run it before you push, see [.github/security/README.md](.github/security/README.md).

### Creating a GitHub Gist Token

1. Sign in to [GitHub](https://github.com).
2. Click your profile picture (top right) → **Settings**.
3. In the left sidebar, scroll down and click **Developer settings**.
4. Go to **Personal access tokens** → **Tokens (classic)**.
5. Click **Generate new token** → **Generate new token (classic)**.
6. Fill in the form:
   - **Note:** give it a name you'll recognize (e.g. `my-app-gist`)
   - **Expiration:** pick how long the token should last
   - **Scopes:** check only **`gist`**
7. Scroll down and click **Generate token**.
8. **Copy the token now.**

## Learning Resources

### Architecture guides

Open a guide by its file name for more information. The guides live in the [docs](docs/) folder, in subfolders that the Pages site shows as Topics groups, so look for the name rather than a path (for example `find docs -name grading-architecture.md`).

- [Direct Messages](#direct-messages) (`direct-message-architecture.md`) — participant-only conversations, search, reactions, read receipts, real-time updates and notifications.
- Help Desk (`help-desk-architecture.md`) — how a lesson question moves from an open request to a private DM with a volunteer and then to resolution.
- [Toolchain Trail pairing](#web-to-terminal-pairing) (`toolchain-architecture.md`) — diagrams of browser and terminal sessions, station checks, setup reports, scoring and Station Helper chat.
- Group chat architecture guide (`group-chat-architecture.md`) — explains groups and group chat: the REST routes, the STOMP WebSocket on port 8589, S3 message storage, a diagram, known issues, and `api/groups.http`.
- Video calls (`calls-architecture.md`) — how DM conversations, groups and courses use call rooms, control access and record attendance.
- Calendar (`calendar-architecture.md`) — class events, appointments, school breaks and the daily schedule Jarvis reads.
- Password recovery (`forgot-password-pipeline.md`) — how Pages, Spring and Flask work together to reset a password.
- Announcement architecture guide (`announcement-architecture.md`) — a small example of the five standard parts (REST controller, entity, JPA repository, service, table initializer), with its routes, a diagram, and `api/announcement.http`.
- AI model architecture guide (`model-architecture.md`) — shared provider configuration, fallback behavior, and how to add or change a model. Start with [AI service keys](#ai-service-keys).
- Spring as a client of OCS Intelligence (`house-model-architecture.md`) — what Spring requests and what the AI service manages.
- Grading architecture guide (`grading-architecture.md`) — AI and manual grades, revisions, student petitions, closing an assignment, and teacher reviews. Try the routes with [api/grading.http](api/grading.http).
- Similarity scan (`similarity-scan.md`) — how teachers compare the latest submissions for an assignment and review similar pairs.
- UI Builder architecture guide (`ui-builder-architecture.md`) — how Spring stores, checks, publishes and shares the Pages UI Builder's page documents: who may edit and see a page, the row lock and versions, the routes, the tables, known issues, and `api/ui-builder.http`.
- Lesson feedback architecture guide (`feedback-architecture.md`) — students' two-step ratings of a team-taught lesson, locked ratings, homework that waits for feedback, and the teachers' live Lesson Summary. Try the routes with [api/lessonfeedback.http](api/lessonfeedback.http).
- Lesson requirements architecture guide (`requirements-architecture.md`) — teachers require "any N lessons of a unit" for chosen students and read who has met it; units come from the Pages sync. Try the routes with [api/lessonrequirements.http](api/lessonrequirements.http).

## Project History

In the OCS computer science pathway, students move beyond individual classes and methods to explore how software components work together. Spring provides a foundation for building APIs, organizing application logic, mapping objects to persistent data, and connecting Java applications to databases and other services.

As students progress into Computer Science A and Honors Capstone, this foundation supports more substantial work: integrating frontend applications with backend services, managing shared data, implementing application workflows, and collaborating on systems that serve real users.

### Implementation Summary

#### Dec 2026

- **[Direct Messages](#direct-messages):** Private conversations now show live typing and read indicators. The new Help Desk connects a student who needs help with a volunteer classmate in a DM.
- **[Web-to-terminal pairing](#web-to-terminal-pairing):** Toolchain Trail tracks setup checks across the browser and terminal, explains failed checks and shows students when their fixes work.
- **Lessons and grading:** Teachers can set unit requirements, track student progress and review submissions with AI and manual grading.
- **Communication:** Teams can join video calls from chat and reply to group messages by email.
- **Calendar:** Jarvis can read the class schedule for the day.
- **Development:** [HTTP walkthroughs](#http-requests-in-vs-code) cover classroom workflows, and [local S3 testing](#local-s3-development) lets developers test file storage without AWS.

#### Aug 2026

- Added [database management scripts](#database-management-workflow-with-scripts) for SQLite and MySQL backups, schema rebuilds and restores.

#### Oct 2025

- Standardized development on Java 21 and documented the VS Code extensions for running and debugging Spring Boot.

#### July 2024

- The Spring Portfolio Starter introduced a Java backend with a browser UI, JWT login and a Jokes API example.
