# AI model architecture
How Spring chooses between Gemini, Groq and OCS Intelligence for chat, hints, reviews, similarity scans, rubrics, grading and UI Builder pages.
- permalink: /spring/ai/model-architecture/

To enable AI services, see [AI service keys in the README](../../README.md#ai-service-keys).
The same setup powers chat, lesson hints, reviews, similarity scans, rubrics and grading.

**Spring calls Gemini and Groq through [AiProviderClient][cloud] and OCS Intelligence
through [AiHouseModelClient][house].** Both clients sit behind [AiGradingRouter][router].
They are peers in the design, but Spring calls them **one at a time**, not in parallel.
The first answer the requesting feature accepts wins.

```text
Chat, hints, reviews, similarity scans, rubrics, grading
                    |
          AiPrompt + requester + answer check
                    |
             AiGradingRouter
             |             |
     AiProviderClient   AiHouseModelClient
     |             |       |
   Gemini         Groq   OCS Intelligence API by default
   personal or system    the key's listed models, in the server's order
```

The branches show **who implements each call**, not the order of attempts.
See the [application and component diagrams][diagrams] for the surrounding services and storage.

- **Understand the service boundary:** [Spring as a client of OCS Intelligence](house-model-architecture.md).
- **Configure a model:** [Add or change a model](#add-or-change-a-model) and [trace an attempt](#trace-an-attempt).
- **Integrate a feature:** [Compare the clients](#where-the-clients-differ) or [change the order](#change-the-order-for-a-use-case).
- **OCS Intelligence and Grading HUB:** [Roll out a model](#roll-out-a-new-ocs-model-without-changing-java) and [check a grading response](#what-grading-hub-expects-from-ocs-intelligence).

## Which model runs first?

There are two independent orders. The router orders **providers and credentials**.
Inside the `house` step, the house client asks **the models the server lists for
its key**, in the server's order ([which model answers](house-model-architecture.md#which-model-answers)).
Changing the models on the key does not move OCS ahead of a teacher's personal Gemini.

| [Router][router] log mode | When | Attempt order |
| --- | --- | --- |
| `live` | Individual actions | Personal Gemini → personal Groq → House → system Gemini → system Groq |
| `personal_then_house` | Build with AI in the UI Builder | Personal Gemini → personal Groq → House |
| `personal_house_then_groq` | Build with AI, when the page told the student Groq may write it | Personal Gemini → personal Groq → House → system Groq, only while House is out of service and within [GroqPageShare][groqpages] |
| `school_first` | Pages batch regrades and similarity scans | House → system Gemini → system Groq → personal Gemini → personal Groq |
| `personal_only` | A submit during the night window, only when the submitter has a personal key | Personal Gemini → personal Groq; a failure queues the revision for the night run |
| `system` | Queues and scheduled work, no requester | House → system Gemini → system Groq |

**The caller chooses the mode, not the clock or the user's role.** A live request with
no personal keys still has an interactive timeout. It skips the first two steps rather
than becoming a background job.

| Use case | Caller and routing decision |
| --- | --- |
| Toolchain or GameBuilder chat | Both helpers use [ToolchainChatService][chat] and `generateForCurrentUser` on the signed-in request thread. |
| Lesson hints | [LessonAiApiController][hints] passes the person asking for help, personal keys first. |
| **Build with AI** in the UI Builder | [UiBuilderAiService][uibuilder] passes the student with `Order.PERSONAL_THEN_HOUSE`: their own key or House. While House is out of service, `Order.PERSONAL_HOUSE_THEN_GROQ` adds a small daily share of the school's Groq key, and never its Gemini key, which somebody pays for. A whole page is a long answer, so its prompt gives House eight minutes (`houseTimeout`) and a personal key 60 seconds. |
| **Check similarity** or **Re-run AI grading** | [SimilarityAiJudge][similarity] and the [submission controller][submission] select `Order.SCHOOL_FIRST` for each pair or batch item. They retain the authenticated initiator for fallback, not the students whose work is being checked. |
| Teacher uses **AI Regrade** during an interview | [Submission controller][submission] passes the authenticated teacher to `grade`. Never look up the student's key on the teacher's behalf. |
| Student submits or revises | [SubmissionAiGrader.autoGrade][grader] passes the acting user outside the night window. During the window it grades right away only when that user has a personal key (`personal_only`); without one, or when those keys fail, it queues the revision for the night run. |
| **Grade now** vs **Run queue now** | [AssignmentAiRegradeService][queue] passes the requester for one item, including a needed rubric. An entire queue run passes `null`, even when a teacher starts it. |
| Night pass or automatic rubric | [Night worker][night] and [rubric service][rubric] use school credentials only. Turning off the schedule does not turn off OCS for live work. |

### Change the order for a use case

| Desired change | Where to make it |
| --- | --- |
| Try a different OCS model first for everyone | Ask OCS to put that model first on Spring's key. Spring follows within `ai.house.models-refresh-minutes` (10). No Java or Spring setting change. |
| Try system Groq before system Gemini everywhere | Reorder the two `SYSTEM` steps in [AiGradingRouter.SCHOOL][router]. This affects every mode that uses the school keys. |
| Try school providers first for chat but keep personal keys first for interviews | Pass `Order.SCHOOL_FIRST` with the authenticated requester at the chat call site. Chat currently uses the default order. |
| Let OCS choose a model based on the task | Spring asks the same listed models, in the same order, for every task today. The [proposed purpose field](house-model-architecture.md#proposal-describe-the-request-purpose) would let OCS make that decision without changing Spring's provider order. |

Do not pass `null` just to prefer OCS for a live user: that removes personal fallback
and changes the timeout. Server queues stay school-only even when started manually.
`Kind` describes the output, not always the feature: hints and similarity scans both use
`JSON`. To distinguish them, pass an explicit purpose rather than inspecting prompt text.

## Where the clients differ

| | Gemini | Groq | OCS Intelligence (house) |
| --- | --- | --- | --- |
| Java entry | [AiProviderClient.generate][cloud], Gemini branch | [AiProviderClient.generate][cloud], Groq branch | [AiHouseModelClient.generate][house] |
| Credential | Personal or system, `x-goog-api-key` | Personal or system, bearer | School house key, bearer. No personal OCS step. |
| Model selection | Model is in the generation URL | `model` in the request body | `model` in the request body: each model from `GET /models` in turn |
| Request | `generateContent`, `contents` and optional `generationConfig` | Chat completions, `messages`, optional JSON mode | Chat completions, `messages`, `stream: false`, optional JSON mode |
| Answer | Join non-thought text parts of the first candidate | [AiAnswer.chatText][answer] | Same parser as Groq; ignores reasoning and strips `<think>` blocks |
| Special handling | A retryable rubric 404 can try a different URL once on the same scheme, host and port | [GroqOutputBudget][budget] can compact grading output or skip Groq when required scores will not fit. [GroqPageShare][groqpages] keeps UI Builder pages inside Groq's minute and a share of its day | Can retry a rejected JSON format without `response_format`, then ask the next listed model on a retryable failure. A failing model is tried last for a while ([which model answers](house-model-architecture.md#which-model-answers)). |

[AiProvider][provider] lists the two cloud providers supported by Profile. It is **not**
a catalog of all models. `HOUSE` is a separate credential source with its own settings,
not a missing enum entry for each model. Personal and system calls to the same cloud
provider use the same endpoint and model, but may use different keys.

[AiPrompt][prompt] selects the request shape and time budget, not the provider order.
`GRADING` and `JSON` request JSON; `RUBRIC`, `TEXT` and `CHAT` request text.
Interactive grading, plain text and ordinary JSON get 15 seconds, rubrics 20, chat 30,
and JSON with a schema 60. Gemini receives the schema; Groq and OCS get JSON mode.
Each cloud request has its own timeout. In `live` mode, house attempts share **one** task deadline,
including the list read, the format retry and every listed model. `school_first` and `system`
house calls wait up to `ai.house.timeout-seconds` (900) for each model, so batch regrades and
similarity scans are not cut to 15 seconds. A prompt can give House a longer deadline than
the cloud with `houseTimeout`, as Build with AI does. In a live request, a slow first model can leave no
time for the next.

## Add or change a model

Keep shipped defaults in [application.properties][properties]. Use deployment overrides
only when a server needs a different value. Never put credentials in the guide, tests or Git.

| Target | Shipped settings | Deployment overrides |
| --- | --- | --- |
| OCS Intelligence | `ai.house.default-preset`, `ai.house.ocs.url`, `ai.house.models-refresh-minutes`, `ai.house.timeout-seconds` | Normally only `AI_HOUSE_API_KEY`. Optional `AI_HOUSE_PRESET`, `AI_HOUSE_URL`, `AI_HOUSE_MODELS_REFRESH_MINUTES`, `AI_HOUSE_TIMEOUT_SECONDS`. There are no model settings: the models come from the key's `GET /models` list. The retired `AI_HOUSE_MODELS` is ignored with a warning. |
| Gemini | `gemini.api.url`, `gemini.api.rubric-fallback-url` | `GEMINI_API_URL`, `GEMINI_RUBRIC_FALLBACK_URL`; school key `GEMINI_API_KEY` |
| Groq | `groq.api.url`, `groq.grading-model` | `GROQ_SERVER`, `GROQ_GRADING_MODEL`; school key `GROQ_API_KEY`. An explicitly blank model disables Groq. |

### Roll out a new OCS model without changing Java

1. **OCS Intelligence:** serve the model and add it to a key. `GET /models`
   relative to the API base must list it, and `POST /chat/completions` must accept
   that exact ID and return OpenAI-compatible `choices[0].message.content` as a
   string. Confirm the key can generate with it, not just list it. To try the
   model by itself, give a test deployment of Spring a separate key that lists
   only the new model. Otherwise add it at the end of Spring's key, where it
   answers only when the models before it fail.
2. **Spring:** nothing to change or save. Spring reads the list again within
   `ai.house.models-refresh-minutes` (10). On **AI queue > Night grading**
   (`/mvc/synergy/ai-queue`), **Test connection** shows what the key lists, and
   **Send test prompt** resets House, reads the list at once and asks the models
   in order.
3. **Both teams:** **Send test prompt** names the model that answered, which is
   the first listed model that could. It does not test a chosen model, a grading
   rubric or cloud fallback. Compare the new model with the others in the
   **House models** table and the `House model answered model=...` log lines.
   Then grade a synthetic assignment and verify the result below.
4. **Promote** the model by moving it up the key's list at OCS. **Roll back** by
   restoring the key's previous models. Spring follows either change within 10
   minutes, with no Spring save or redeploy.

[House settings][settings] resolve each field from saved `ai_house_settings` first,
then deployment overrides, then shipped defaults. A saved **None** disables the house
step. **Reset to defaults** removes all saved settings, including the saved key and
schedule. Teachers can inspect settings; only admins can save or test them.
`AI_KEY_ENCRYPTION_KEY` is needed to store keys through the UI, not to read the
house key from the server environment. See [key management][keys].

### Add a server or provider

- **Another OpenAI-compatible service instead of OCS:** [configure a custom House](house-model-architecture.md#replace-ocs-with-your-own-house).
  This replaces the endpoint rather than adding a second one. The server-specific localhost presets are deprecated.
- **Another model on Gemini or Groq:** change the corresponding setting above. Test
  both personal and school calls. A model swap does not need a new router step.
- **Another independent provider:** implement its request, answer parsing and error
  classification. Add its credentials and step in [the router][router]. For a new
  Profile provider, also extend [AiProvider][provider], the cloud client's two-provider
  branches, metadata validation and Profile UI. Adding only an enum value is not enough:
  [AiConnectionService][connections] enumerates those values for every user's status.

## What Grading HUB expects from OCS Intelligence

[AssignmentAiGradingService][grading] supplies the rubric, evidence and component IDs.
For an assignment without separate weighted components, a valid example of the **text
inside** `choices[0].message.content` is:

```json
{
  "grade": 0.88,
  "components": [{"component": "Assignment", "attempted": 1, "earned": 0.95}],
  "understanding": "Explains why the loop stops.",
  "execution": "Handles ordinary lists but misses the empty case.",
  "engagement": "Includes two worked examples.",
  "rationale": "The solution is nearly complete with one boundary case missing.",
  "nextStep": "Add a test for an empty list."
}
```

Use a normalized band, not points or a percentage. Return each supplied component
exactly once, even if unattempted, with `0 <= earned <= attempted <= 1`. All five
explanations must be nonblank and at most 240 characters each. See [six-band
validation][assessment] and [one- and two-component examples][fixtures].
Spring applies the assignment's weights, can lower an ineligible band, and converts
the result to points. The model does not write grades or decide manual overrides.

**An HTTP 200 is not a successful grade.** The feature checks each answer inside
`generate(prompt, requester, readAnswer)`. Throw `AiProviderFailure.InvalidAnswer`
for an unusable result so the next listed model or provider can try. Keep writes out of the
callback: [SubmissionAiGrader][grader] records at most one result against the original
revision. A changed revision, closed assignment or manual override still matters.

## Trace an attempt

For example, a school-only request can produce this path:

```text
path=[house:key_missing, system/gemini:http_402(38ms), system/groq:ok(900ms)]
```

No work went to OCS, Gemini reported a billing error, and Groq supplied the accepted
answer. `house:model_unconfigured` instead means no house server is chosen; check for
a saved **None** and the base URL. `house:server_unreachable`, `house:server_not_responding`
and `house:no_models_listed` mean the server is [out of service](house-model-architecture.md#when-the-server-is-down)
until a background check finds it again.

The `AI route` line reports **one house step**. For the actual model ID, enable
`logging.level.com.open.spring.mvc.aiconnections.AiHouseModelClient=INFO` and look for
`House model list read models=...`, `House model answered model=...` or
`House model failed model=...`. Check the grading outcome separately. Do not log
keys, provider bodies or student work.

Missing keys, duplicate credentials for the same provider and oversized Groq grading
output are skipped. [Retryable failures][failure] include quota errors, timeouts,
truncation and invalid answers. Explicit safety refusals and interruptions **stop**
the route. See [route diagnostics][diagnostics] and [grading policy][policy].

Run the focused checks from the repository root; these use test providers, not live keys:

```sh
./mvnw test -Dtest='AiGradingRouterTest,AiProviderClientTest,AiProviderConfigurationTest,GroqOutputBudgetTest,AiRubricAssessmentTest,AiHouseModelClientTest,AiHouseModelRosterTest,AiHouseHealthTest,AiHouseSettingsRepositoryTest'
```

When changing order, assert the actual call sequence and which keys were **never**
read, not just the final answer. [Router tests][tests] cover live and system paths,
an unusable answer from one house model, missing keys, timeouts and refusals.

[diagrams]: ../../.github/modernize/assessment/engines/facts/architecture-diagram.md
[router]: ../../src/main/java/com/open/spring/mvc/aiconnections/AiGradingRouter.java
[cloud]: ../../src/main/java/com/open/spring/mvc/aiconnections/AiProviderClient.java
[house]: ../../src/main/java/com/open/spring/mvc/aiconnections/AiHouseModelClient.java
[settings]: ../../src/main/java/com/open/spring/mvc/aiconnections/AiHouseSettingsRepository.java
[prompt]: ../../src/main/java/com/open/spring/mvc/aiconnections/AiPrompt.java
[provider]: ../../src/main/java/com/open/spring/mvc/aiconnections/AiProvider.java
[connections]: ../../src/main/java/com/open/spring/mvc/aiconnections/AiConnectionService.java
[failure]: ../../src/main/java/com/open/spring/mvc/aiconnections/AiProviderFailure.java
[answer]: ../../src/main/java/com/open/spring/mvc/aiconnections/AiAnswer.java
[budget]: ../../src/main/java/com/open/spring/mvc/aiconnections/GroqOutputBudget.java
[groqpages]: ../../src/main/java/com/open/spring/mvc/aiconnections/GroqPageShare.java
[submission]: ../../src/main/java/com/open/spring/mvc/assignments/AssignmentSubmissionAPIController.java
[grader]: ../../src/main/java/com/open/spring/mvc/assignments/SubmissionAiGrader.java
[grading]: ../../src/main/java/com/open/spring/mvc/assignments/AssignmentAiGradingService.java
[assessment]: ../../src/main/java/com/open/spring/mvc/assignments/AiRubricAssessment.java
[queue]: ../../src/main/java/com/open/spring/mvc/assignments/AssignmentAiRegradeService.java
[night]: ../../src/main/java/com/open/spring/mvc/assignments/AssignmentNightGradingService.java
[rubric]: ../../src/main/java/com/open/spring/mvc/assignments/AssignmentRubricService.java
[uibuilder]: ../../src/main/java/com/open/spring/mvc/uibuilder/UiBuilderAiService.java
[similarity]: ../../src/main/java/com/open/spring/mvc/assignments/SimilarityAiJudge.java
[chat]: ../../src/main/java/com/open/spring/mvc/toolchain/ToolchainChatService.java
[hints]: ../../src/main/java/com/open/spring/mvc/lessonbuilder/LessonAiApiController.java
[properties]: ../../src/main/resources/application.properties
[fixtures]: ../../src/test/java/com/open/spring/mvc/assignments/SixBandGradingFixtures.java
[tests]: ../../src/test/java/com/open/spring/mvc/aiconnections/AiGradingRouterTest.java
[keys]: ../profile/personal-ai-keys.md#settings
[diagnostics]: ../profile/personal-ai-keys.md#targeted-diagnostics
[policy]: ../grading-architecture.md#provider-fallback
