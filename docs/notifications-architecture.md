# Chat Alerts Architecture (email, text, statuses, saved messages)

## Overview

Three packages give Pages' Messages (`/dm`) its Slack-style extras:

- **`mvc/notifications`**: email and text alerts for chat messages, the on/off switches for each, the phone number from `/login`, pausing notifications, and chat statuses ("🏫 In class").
- **`mvc/savedmessages`**: Saved for later, one person's list of bookmarked messages.
- **`mvc/reactions`** grew from six reactions to sixteen (`Reaction` enum).

Phone push (Web Push, `mvc/push`) is unchanged; it now also stays quiet while someone has paused notifications.

| Area | Location |
|---|---|
| Java | `src/main/java/com/open/spring/mvc/notifications/`, `.../mvc/savedmessages/` |
| HTTP tests | `api/notifications.http` |
| Unit tests | `src/test/java/com/open/spring/mvc/notifications/`, `.../savedmessages/` |
| Pages | `_projects/systems/messages/js/notification-settings.js`, `saved-items.js`, `thread-panel.js`, `mentions.js`; `_projects/systems/login/js/phone-alerts.js` |

## Who gets an alert

| Message | Who hears about it | Channels |
|---|---|---|
| A direct message (1:1 or group DM) | Every other participant | Push, email, text |
| A group message that `@mentions` someone | The members it mentions (`@Name` or `@uid`) | Push, email, text |
| A group message with `@here`, `@channel` or `@everyone` | Every member, but only in a group of at most 50 (`MentionParser.WHOLE_GROUP_LIMIT`), so nobody can alert a whole class | Push, email, text |
| A thread reply (`[[thread:<id>]]` body) in a group | Whoever wrote the message the thread is under, and everyone who already replied in it | Push, email, text |
| A pin or unpin (`[[pin:…]]` alone) | Nobody | – |
| A reaction | Nobody | – |

The sender never hears about their own message.

## How a message becomes an email or a text

```mermaid
flowchart LR
    DM["DirectMessageService.postMessage"] --> MNS["MessageNotificationService.notify"]
    GR["GroupChatRealtimeService.publishMessage"] --> GMA["GroupMessageAlerts.afterMessage"]
    GMA -->|"mentions, thread"| MNS
    GMA --> Push["PushNotificationService"]
    DM --> Push
    MNS -->|"after commit, background thread"| Pref[("notification_preference")]
    MNS --> Throttle["NotificationThrottle"]
    MNS --> Mail["NotificationEmailSender (SMTP, then FormSubmit)"]
    MNS --> Sms["SmsSender (Twilio, or carrier gateway)"]
```

For each recipient, `MessageNotificationService.deliver`:

1. reads their `NotificationPreference` (no row means the defaults: email on, texts on);
2. stops if they paused notifications (`snoozeUntil` is in the future);
3. emails the address on their account (`Person.email`, the one they sign in with) if email is on;
4. texts their saved phone if texts are on and `SmsSender.canText` (Twilio configured, or a carrier with a gateway);
5. sends each only if `NotificationThrottle` allows it: **one per conversation per cooldown** (email 5 minutes, text 2 minutes), and **at most 20 an hour** per person per channel.

Delivery runs on one daemon thread (`chat-alerts`) after the message's transaction commits, so a slow mail server never slows a send, and an alert never points at a message that rolled back. The throttle is in memory: a restart forgets it, which at worst sends one extra alert.

`DirectMessageService` and `GroupChatRealtimeService` take the alert services as optional `@Autowired(required = false)` fields, not constructor arguments, so the services the existing tests build by hand still work and simply send nothing.

`GroupMessageAlerts.afterMessage` reads the group again in a read-only transaction of its own: its members load lazily and `spring.jpa.open-in-view=false`.

### Email

`NotificationEmailSender` sends through the existing `Email` helper: SMTP (`EMAIL_USERNAME` / `EMAIL_PASSWORD`, or `spring.mail.*`), and FormSubmit when SMTP can't deliver. An email quotes the message as plain text (markers and HTML removed, 400 characters at most), links to the conversation on Pages, and says how to turn the emails off.

### Text messages

`SmsSender` has two routes:

| Route | When | How |
|---|---|---|
| Twilio | `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN` and `TWILIO_FROM_NUMBER` are set | One POST to Twilio's Messages API (no SDK dependency) |
| Carrier gateway | No Twilio, and the person picked their carrier on `/login` | A short email to `<number>@<gateway>` (`SmsCarrier`), which the carrier delivers as a text. Free, slower, and less reliable |

With neither, `canText` is false and Pages tells the person to pick a carrier. A text is at most 155 characters: `OCS <sender>: <words…> <link>`.

Phone numbers are stored in E.164 (`PhoneNumbers.normalize`: ten digits are read as +1). The API only ever answers with the last four digits (`•••• 0123`).

## Configuration (`application.properties`)

| Property | Env | Default |
|---|---|---|
| `notifications.enabled` | `NOTIFICATIONS_ENABLED` | `true` |
| `notifications.pages-url` | `PAGES_URL` | `https://pages.opencodingsociety.com` (where links in emails and texts point) |
| `notifications.email.cooldown-seconds` | `NOTIFICATIONS_EMAIL_COOLDOWN` | `300` |
| `notifications.sms.cooldown-seconds` | `NOTIFICATIONS_SMS_COOLDOWN` | `120` |
| `notifications.hourly-cap` | `NOTIFICATIONS_HOURLY_CAP` | `20` |
| `notifications.sms.twilio.*` | `TWILIO_ACCOUNT_SID`, `TWILIO_AUTH_TOKEN`, `TWILIO_FROM_NUMBER` | empty (carrier gateways) |

## Routes

Every route needs a signed-in account (the `/api/**` rule) and acts on the signed-in person only.

| Method | Route | What it does |
|---|---|---|
| GET | `/api/notifications/preferences` | `{emailEnabled, smsEnabled, email, hasPhone, phone, carrier, canText, smsProvider, snoozeUntil, status}` |
| PUT | `/api/notifications/preferences` | `{emailEnabled?, smsEnabled?}`: /dm's Email alerts and Text alerts buttons |
| GET | `/api/notifications/carriers` | `{carriers: [{key, label}], carrierNeeded}` |
| PUT | `/api/notifications/phone` | `{phone, carrier}`; saving a phone turns texts on. 400 for a number that isn't one |
| DELETE | `/api/notifications/phone` | Forgets the phone |
| PUT / DELETE | `/api/notifications/snooze` | `{minutes}` pauses email, texts and push (at most a week); DELETE resumes |
| PUT / DELETE | `/api/notifications/status` | `{emoji, text, minutes}`; `minutes` 0 or absent keeps it until cleared |
| GET | `/api/notifications/statuses?uids=a,b` | `{uid: {emoji, text, expiresAt}}` for those with a status now (at most 200 uids) |
| POST | `/api/notifications/test` | `{channel: "email" \| "sms"}`: 202 sent, 409 can't reach you, 502 provider refused |
| GET | `/api/chat/saved` | Your saved messages, newest first |
| PUT | `/api/chat/saved/{type}/{chatId}/{messageId}` | Save one (`type` is `dm` or `group`), with `{excerpt, senderName, chatName}`; saving twice keeps the first. 409 past 500 |
| DELETE | `/api/chat/saved/{type}/{chatId}/{messageId}` | Remove one; 204 either way |

## Tables

Both are created by idempotent `CREATE TABLE IF NOT EXISTS` on boot (`NotificationPreferenceTableInitializer`, `SavedMessageTableInitializer`), on SQLite and MySQL, since Hibernate runs with `ddl-auto=none`. Nothing changes the `person` table: each row points at `person(id)` with `ON DELETE CASCADE`.

- `notification_preference`: one row per person (unique `person_id`), made the first time they change a setting.
- `saved_message`: unique on `(person_id, chat_type, chat_id, message_id)`.

## Threads and markers

A thread reply is an ordinary message whose body starts with `[[thread:<parent id>]]`, like the other chat markers (`[[reply:…]]`, `[[files:…]]`, `[[pin:…]]`), so threads need no new storage and work for DMs (numeric ids) and groups (UUIDs) alike. `MentionParser.threadParent` reads it, and `PushNotificationService.CHAT_MARKER` and `MentionParser` leave it out of any notification text. Pages lists the same marker names in `chat-reply.js`'s `ANY_MARKER_PATTERN`.

## Known limits

- The throttle and the pause apply per server instance and the throttle is in memory.
- Carrier gateways are best effort: some carriers delay or drop gateway mail. Twilio is the reliable route.
- A group's @mentions match the display name as the group lists it, or the uid; a nickname isn't a mention.
