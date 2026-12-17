# Calls: the TV quiz and paper answer cards

A moderator runs a quiz in a class's call: the TV shows each question at room scale with its time, phones
in the class answer on `/calls/play/?course=CSA`, and at the end the TV shows each team's total for a
minute before it goes back to its signage. Students without a phone hold up a printed answer card that the
teacher's phone reads. It is practice: nothing is graded, and nobody is ranked. The code is
`com.open.spring.mvc.calls.quiz`.

## Settings

| Setting | Default | What it does |
| --- | --- | --- |
| `calls.quiz.poll-ms` | `1500` | How often a phone asks for the quiz (it waits longer while Spring is busy). |
| `calls.quiz.max-questions` | `30` | The most questions in a set. |
| `calls.quiz.max-seconds` | `120` | The longest a question stays open. |

The defaults live in `CallQuizProperties`; pages read them from `GET /api/calls/settings`
(`quiz.poll-ms`, `quiz.max-questions`, `quiz.max-seconds`). The quiz needs no switch: it runs only in a
class's call, for its moderators, on either transport (it rides the room envelope and the TV feed, not the
media).

## Sets

A set belongs to one class: a title and 1 to `max-questions` questions, each with its text, optional code
(shown as code), 2 to 4 choices, the right one (`answer`, from 0) and 5 to `max-seconds` seconds (20 when
left out). `helpers/fixtures/quiz-3.json` in the test setup imports as it is, with `course` added.

- A teacher's set is approved as it is made (unless sent with `draft: true`).
- A student's set is a draft until they send it with `propose: true`; only staff approve it, and then it
  is locked to the student (403 `QUIZ_LOCKED`).
- A student sees their own sets and the titles and question counts of approved ones (`questions` is
  null): never another student's draft, never an answer before the quiz.

## A run

`start` takes an approved set of the call's class (409 `QUIZ_NEEDS_CLASS` outside a class call, 409
`QUIZ_NOT_APPROVED`). `next` shows the next question at once and opens it for its seconds; after the last
question it ends the quiz. `reveal` closes the question and shows the right answer and how many chose each
one. `end` shows team totals; a minute later the quiz is gone.

A phone's answer is `{index, choice}`: the first answer to a question stands (a second one answers the
first), and an answer after the time, or for another question, is 409 `QUIZ_CLOSED`. A student's team is
the first group of theirs, by name, whose course is the class (a capstone team), not the class group;
everyone else plays as `Class`. A team's total is its right answers.

Runs live in memory, one per call: a restart or the call's end ends them.

## Paper cards

Staff give each student of a class a numbered card (`PUT /api/calls/quiz/cards`, a new list replaces the
old; 1 to 99, one card each, students in the class only). The Pages cards page prints them with A to D on
the edges; the teacher's scanner (the phone's camera where the browser has `BarcodeDetector`, or a grid of
card numbers to tap) sends what it read as `card-answers`. A card counts as its student's answer until the
reveal; a student who answered on a phone keeps that answer (`already`), and a card nobody holds is
reported back (`unassigned`).

## Who sees what

- The phone (`GET /api/calls/{id}/quiz`, with an `ETag`; `If-None-Match` answers 304 when nothing changed
  for that student): `state` (`none`, `waiting`, `question`, `revealed`, `ended`), `pollMs`, `serverTime`,
  the question without its answer, `endsAt`, `open`, the student's own `mine`, their `team`, and after the
  reveal `reveal: {answer, counts}`; at the end `teams: [{name, points}]`.
- The call page's `quiz` room section and the TV's `quiz` feed section: the same question, how many
  answered (`answered`, `teamsAnswered` of `teamsPlaying`), the counts after the reveal and the team
  totals. Neither ever holds a student's name or uid, with or without a teacher present, and nothing ranks
  a student.

## Routes

| Route | Who | What |
| --- | --- | --- |
| `GET /api/calls/quiz-sets?course=` | members of the class | The sets this person may see. |
| `POST /api/calls/quiz-sets` | members of the class | `{course, title, questions, propose?, draft?}`. 400 `QUIZ_NOT_VALID`, 404 `UNKNOWN_CONTEXT`. |
| `PUT /api/calls/quiz-sets/{id}` | its owner before approval, or staff | The same body. 403 `NOT_YOURS`, `QUIZ_LOCKED`. |
| `DELETE /api/calls/quiz-sets/{id}` | its owner before approval, or staff | 204. |
| `POST /api/calls/quiz-sets/{id}/approve` | staff | Approves a proposed set. |
| `POST /api/calls/{id}/quiz/start` | a moderator of the call | `{setId}`. |
| `POST /api/calls/{id}/quiz/next`, `/reveal`, `/end` | a moderator of the call | The run's state, as the room section shows it. |
| `GET /api/calls/{id}/quiz` | members of the class | The phone's view, with an `ETag` (also in the body as `etag`, since a page on another origin can't read the header). |
| `POST /api/calls/{id}/quiz/answer` | members of the class | `{index, choice}`: `{index, choice}` that stands. |
| `PUT /api/calls/quiz/cards` | staff | `{course, assignments: [{card, uid}]}`: `{course, cards: [{card, uid, name}]}`. 400 `CARDS_NOT_VALID`. |
| `GET /api/calls/quiz/cards?course=` | staff | The class's cards. |
| `POST /api/calls/{id}/quiz/card-answers` | a moderator of the call | `{index, answers: [{card, choice}]}`: `{counted, unassigned, already}`. |

Every route checks the page's origin. The staff routes are in `SecurityConfig`'s calls block and
`data/permissions.json`; the rest are member routes, and each handler checks the class or the moderator.

## What it keeps

`call_quiz_set` (`CallQuizSetTableInitializer`): the sets, their questions as JSON text, owner and
status. `call_quiz_card` (`CallQuizCardTableInitializer`): each class's card numbers and their students.
Answers are never stored: they live with the run and go when it ends.

Tests: `CallQuizHttpTest`, `CallQuizCardsTest`, `CallQuizPersistenceTest` (SQLite), `PermissionsPolicyTest`.
