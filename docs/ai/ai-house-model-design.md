# House AI design: grading first, conversation next
The design and acceptance plan for proving that OCS Intelligence can grade a submission through Spring, then hold a useful conversation.
- permalink: /spring/ai/house-model-design/

**First prove that OCS Intelligence can grade a submission through Spring.
Then prove it can hold a useful conversation.** Both use the existing API.
Neither milestone needs a new request field, a new model alias or a change
to provider order.

This is the design and acceptance plan for the Spring and OCS Intelligence
teams. The [House architecture guide](ai-house-model-architecture.md) describes
the client as it runs today. A successful cloud fallback keeps a feature working,
but it does **not** demonstrate that House is ready.

- [How Spring chooses a House model](#how-spring-chooses-a-house-model), and
  [why it stopped configuring a primary and backup model](#why-spring-stopped-configuring-a-primary-and-backup-model).
- The [limitations](#limitations) of that approach.
- [What Spring asks of OCS Intelligence](#request-to-ocs-intelligence-describe-the-models-through-the-api):
  a yes-or-no answer for each model, read from the API rather than written into Spring.

## The boundary between the teams

Spring describes the work and decides whether the answer is usable.
OCS Intelligence, at `ai.opencodingsociety.com`, decides how to serve it.
`house` is Spring's name for the shared provider, not a particular model or GPU.

| Decision | Spring | OCS Intelligence |
| --- | --- | --- |
| Who may ask? | Authenticate the user, check permissions and choose the permitted credentials. | Authenticate the service request and enforce service limits. |
| What is the task? | Supply instructions, relevant evidence or conversation history, and the required answer format. | Return an answer in that format or an explicit error. |
| Which models? | Ask the models listed for its key, in the listed order, and learn which ones answer. Never name a model. | Choose the models for Spring's key and list them in the order to try them. |
| How is it served? | Call one public API within a time budget. | Manage model versions, serving software, GPUs, memory, capacity and load balancing. |
| What happens on failure? | Validate the answer, try the next listed model, then decide whether another provider may try. | Return an accurate status and error text. In the alias design, retry or switch internal models within the request budget. |
| Who acts on the answer? | Apply business rules, persist a grade or return a reply to the user. | Never write a grade or decide permissions, overrides or assignment state. |

**The test of independence:** OCS should be able to replace its models and
hardware without a Spring release. For models this now holds: OCS changes the
models on Spring's key, and Spring follows within 10 minutes. Another team should be able to implement
the same API and [replace House](ai-house-model-architecture.md#replace-ocs-with-your-own-house)
through configuration, without adding a Java client or a server-specific preset.

## Milestone 1: grade a submission with House

Use the existing `model` and `messages` request. Spring sends a rubric,
the submission evidence and the component IDs. House returns an assessment,
not a final gradebook entry.

### First end-to-end check

1. **OCS team:** Scope Spring's service key to the models Spring should use, in
   the order to try them, and confirm `GET /models` lists exactly those. Every
   listed model must also generate with `POST /chat/completions`, because Spring
   asks each listed model before it decides House is down. Paths are
   relative to the API base. Return a complete, non-streaming answer as a string
   in `choices[0].message.content`. For grading, that string contains the
   [assessment JSON](ai-model-architecture.md#what-grading-hub-expects-from-ocs-intelligence).
2. **Spring admin:** Set `AI_HOUSE_API_KEY` on a test deployment and restart it.
   Check **AI queue > Night grading** for saved settings that override the
   [defaults](../../src/main/resources/application.properties). **Test connection**
   only reads the model list. **Send test prompt** asks the listed models in order
   and names the one that answered. The **House models** table then shows each
   model's result. These establish connectivity and generation, not
   grading quality. The night schedule need not be enabled.
3. **Grading HUB team:** Use an open test assignment with a known rubric and
   readable synthetic work. Start with one component and no manual override.
   Filter the dashboard to that submission and use **Re-run AI grading**.
   Each `POST /api/submissions/ai-grade/batch/{submissionId}` tries House
   first even with personal keys connected. Individual **AI Regrade** remains
   personal-first.
4. **Both teams:** Match the submission ID in the `AI route` line to the
   grade outcome for that revision. Require `task=grading`, `mode=school_first`, `result=served by=house`
   and `AI_GRADE_APPLIED`. Read the stored grade and feedback. A model list,
   a test prompt, HTTP 200 or a grade served by Gemini or Groq is not a pass.

### Before relying on House for grading

| Check | Expected result |
| --- | --- |
| Weighted submission with a deliberately missing requirement | House accounts for every component once. Spring checks `0 <= earned <= attempted <= 1`, applies its weights and enforces the [six-band policy](../grading-architecture.md#ai-scoring-policy). A teacher compares the rationale and next step with the evidence. |
| Same work through the background queue | The route reports `mode=system` and `served by=house`. No personal keys are used. Check the recorded revision and outcome, not just queue completion. |
| A manual override, a newer revision or a closed assignment | The override remains effective; a stale or closed submission receives no new grade from the old request. |
| Malformed or truncated assessment, or an unavailable endpoint | In an isolated test, verify the invalid answer is never recorded. An eligible fallback can supply one valid result. If none succeeds, the submission stays saved. |
| One listed model stopped, removed from the gateway, or returning invalid JSON | The next listed model answers the same request. The **House models** table shows the failure, and that model is tried last until its period ends. |

Track House acceptance separately from total grading success. Record the task,
provider, elapsed time and outcome, not credentials, prompts or student work.
Review failures against the [route diagnostics](ai-model-architecture.md#trace-an-attempt)
before changing models or timeouts.

## Milestone 2: conversation

Use the same endpoint and authentication. Spring sends the helper's instructions,
recent turns and the current question. House returns conversational text, not
assessment JSON. Spring remains responsible for the context and teaching rules;
the service does not need to retain a student's conversation between calls.

1. Run **Station Helper chat** in [cspathway.http](../../api/cspathway.http) with
   a test account without personal keys. Ask a follow-up that depends on the
   first answer and include the previous turns in `history`.
2. Try the [GameBuilder Build Helper](../../api/gamebuilder.http). Check that the
   reply explains the supplied error and gives a useful next step without
   writing the student's whole solution.
3. Require `task=chat` and `result=served by=house` for each successful House
   turn. Check the returned `answer` for relevance, continuity and responsiveness.
   Test a provider outage separately to confirm fallback still works.

Do not use a successful background grade as a latency test. Today's interactive
House budget is 15 seconds for grading and 30 seconds for chat, shared by every
listed model and the JSON-mode retry. A long background timeout cannot extend it. See
[request budgets](ai-model-architecture.md#where-the-clients-differ).

## How Spring chooses a House model

Spring names no House models; the service key decides. Spring reads `GET /models`
with that key, reads it again when a request finds the last read 10 minutes old
(`ai.house.models-refresh-minutes`; there is no timer), and asks the listed models
one at a time in the listed order. The first answer the feature accepts wins.

For each model Spring records its answers, average time and failures, shown in
the **House models** table on **AI queue > Night grading**. A model that fails in
a way that points at the model is tried last for a while. That covers no copy
running, a server error, an unusable answer, or no answer within the background
timeout. The period is 10, 20, 40, 80, 160, then 240 minutes, or 60, 120, then
240 minutes for a timeout. A usable answer puts the model back in its listed
place. Speed is shown but never changes the order, because OCS's order is the policy.

House goes out of service, and system Gemini then system Groq take over, only
when the connection is refused, the list can't be read because the server is
down, the list is empty, or every listed model was unavailable, timed out or
not offered. The rules are in [Which model answers](ai-house-model-architecture.md#which-model-answers).

## Why Spring stopped configuring a primary and backup model

Until this change Spring shipped two names in `ai.house.ocs.models`: `qwen3.8:27b`,
then `bonsai2.5:27b` as the backup. The findings below come from requests to the
live gateway with a test key, from LiteLLM's source and from the old code. The
last two rows were found while building model discovery.

| What we found | Why it mattered | What Spring does now |
| --- | --- | --- |
| The configured primary, `qwen3.8:27b`, was no longer on the gateway. LiteLLM answered 400 "Invalid model name". | Every JSON request (grading, similarity, hints) spent two requests on it, the second a retry without `response_format`, before reaching the backup. Text and chat spent one. Nothing showed that the primary was gone. | No model names are configured. Spring asks only the models the key lists. A name the gateway says it doesn't offer is left out until the list is read again. |
| The backup sat behind the same gateway as the primary. | It couldn't help when the gateway was down, and the old code skipped it whenever the server looked down. It helped only when the primary alone was broken. | A refused connection takes House out at once, and system Gemini, then system Groq, take over. Any other listed model serves as a backup when one model fails. |
| One model's 502 or 503 took all of House out. | LiteLLM reports per model, so one stopped model turned House off while the other models still worked. | Only that model is tried last for a while. House goes out only when every listed model fails that way. |
| An invalid name went through the general error rules. LiteLLM's text matched none of their limit words, so it became a rejected request and the JSON-mode retry ran. | Two requests for each invalid name. | The model-name check comes first, so an invalid name costs one request. |
| **Test connection** only listed models. | It passed while the listed models couldn't answer. | **Send test prompt** asks the listed models in order and names the one that answered. The **House models** table shows each model's last result. |
| The listed models differ widely in speed and answer quality. | A fixed pair can't follow that, and Spring can't judge quality beyond "it passed the feature's checks". | Spring records and shows each model's answers, failures and average time. Only OCS sets the order, by scoping the key. |
| LiteLLM reuses statuses. 408 means it stopped waiting. 500 is its own error or "can't connect to the model". 429 is busy or "no deployments available". 403 is a refused key or a content-policy refusal. | Reading the status alone would take House out for a busy model, or keep it in when nothing can answer. | [AiHouseFailure](../../src/main/java/com/open/spring/mvc/aiconnections/AiHouseFailure.java) reads the status together with the error text. A text it doesn't recognize is an ordinary failure, so House is never taken out by mistake. |
| Discovery adds a request that can fail: the list read. | A failed list read is not the prompt's fault and must not stop the route. | A failed read keeps the last list until the next refresh. With no list it fails as an ordinary failure, and the router moves on. A refused connection, a 502 or 503, or a gateway timeout on the list takes House out. |
| A content-policy refusal and a refused key can both arrive as 403. | A refusal must stop the route, as it does for Gemini and Groq. A refused key is House's own problem. | A content-policy refusal stops the route. A refused key fails House alone and leaves it in service, because only an admin can fix the key. |

The retired settings `ai.house.ocs.models`, `ai.house.models` and `AI_HOUSE_MODELS`
are ignored, with a warning in the log.

## Limitations

### What Spring learns

- **Memory only.** What Spring learns is kept in memory. A restart forgets it,
  and the next request reads the list again.
- **"Usable" is narrow.** It means only that the answer passed the feature's
  checks, such as valid assessment JSON. Spring can't tell a good grade from a
  poor but valid one, so teachers' review remains the quality check.
- **One token isn't real work.** The out-of-service check asks each model for one
  token. A model can pass it and still hang on real work.
- **A refused model comes back.** A model the gateway lists but refuses is left
  out only until the next list read, then tried again.
- **Per server.** Changing the server URL clears everything learned.

### What depends on OCS

- **Every listed model is tried** until OCS scopes Spring's key. That includes
  models never meant for grading or chat, and the model listed first is asked
  first, whatever its size.
- **Error texts.** Telling a stopped model from a busy one depends on LiteLLM's
  and Ollama's error texts ([request 7](#request-to-ocs-intelligence-describe-the-models-through-the-api)).
  If a text changes, Spring reads it as an ordinary failure: the next model is
  tried and House stays in service, so a down server takes longer to be taken out.
- **Unknown limits.** Spring doesn't know the key's limits on requests at once,
  requests per minute or tokens per minute, and sets no concurrency limit of its
  own. A batch can reach them. A 429 is recorded as busy and doesn't move the
  model. Requests that run together may each read the list when it is due.
- **Proxy timeouts.** A proxy in front of the gateway may cut long requests short,
  for example with a 504 at 60 seconds. Background work would then see a timeout
  from a model that was still working. This hasn't been verified.
- **Version.** The deployed LiteLLM version is unknown. The error texts Spring
  reads were checked against current LiteLLM source.
- **No list, no House.** A server without `GET /models` never answers Spring and
  is never taken out of service. Every request's list read fails as an ordinary
  failure, and the router moves on. An invalid `AI_HOUSE_URL` fails the same way.
  The AI queue page rejects a URL that isn't http or https.

### Costs Spring accepts

- **A shared interactive budget.** A waiting user's 15 seconds (grading) or 30
  seconds (chat) is shared by every listed model and the JSON-mode retry. A slow
  first model can use all of it, so later models aren't asked. Running out never
  takes House out.
- **A hung server is slow to give up on.** Background work waits the full timeout
  (900 seconds) on the first model, then up to 60 seconds for a one-token check on
  each remaining model: 900 + 60 × (models − 1) seconds. With four listed models
  that is up to 18 minutes for one item before system Gemini is tried. Later work
  skips House while it is out of service.
- **Cold models.** A model that is still loading may need more than the 60-second
  check timeout, so a check can fail while it loads. The next check tries again.
- **Ordinary failures never take House out.** A generic 500 from every model
  could be the request's fault, so each request tries every model and House stays
  in service. A prompt longer than a model's context is likewise tried once on
  each model.
- **The admin's test can be slow.** **Send test prompt** follows the background
  rules, so it can take minutes on a slow server.
- **A refused key is quiet.** It fails House at once and leaves it in service.
  It shows only in the logs, as `house:http_401` or `house:http_403` on the route
  line, and in **Send test prompt**'s message.
- **Some statuses stop the route.** A chat response of 3xx, 405 or 409 stops the
  whole route, as it does for Gemini and Groq.

## Request to OCS Intelligence: describe the models through the API

Spring needs a yes-or-no answer it reads from the API, not names it must keep up
to date. If OCS wants grading to use a Qwen model, Spring should never test a
Bonsai model. The list for Spring's key gives that answer:

- **Listed means approved.** A model listed for Spring's key may be used for
  Spring's work, and the list order is the order to try them.
- **Not listed means never asked,** not even by the out-of-service check.
- **An empty list means none.** Spring takes House out and checks again on its
  widening schedule: 10 minutes, doubling to 4 hours.

Spring already follows this. A request reads the list again once it is 10 minutes
old, and the first request after an admin saves, resets or sends a test prompt
reads it at once. The requests below make the answer
accurate and tell Spring what it can't learn by asking. None needs a new endpoint,
a request field, or model names in Spring's code or settings. Replace `$KEY` with
Spring's key; never paste a key into an issue or chat.

1. **Scope Spring's key to the models it should use, in try order.** In LiteLLM,
   set the key's `models`, or an access group, to those names, first choice first.
   - Spring asks only those, in that order.
   - Check: `curl -s -H "Authorization: Bearer $KEY" https://ai.opencodingsociety.com/v1/models`
     lists exactly those names in that order.
2. **Give each purpose its own key if grading and chat need different models.**
   - Spring would need a setting for a second House key, which doesn't exist yet.
     Until then one key serves grading, similarity, rubrics, hints and chat, so its
     list must suit all of them.
   - Check: each key's `/v1/models` lists only that purpose's models.
3. **Hide models that can't answer.** Turn on LiteLLM's `background_health_checks`
   and set `general_settings.model_list_healthy_only: true`, so `/models` leaves
   out a model whose copies are all unhealthy.
   - Spring doesn't ask a hidden model, rather than waiting for it to fail.
     Without health results LiteLLM still lists every model, and hiding doesn't
     block requests, so Spring keeps handling failures as it does now. Spring
     could instead send `?healthy_only=true` on its list request, a small change.
   - Check: stop one model, wait for the next health check, and read `/v1/models`.
4. **Describe each model in `model_info`:** `description`, `max_input_tokens`,
   `max_output_tokens` and `supported_openai_params`, including whether
   `response_format` is supported. LiteLLM returns these from `GET /model_group/info`,
   at the gateway root rather than under `/v1`. For a key that isn't an admin key,
   it returns only the models that key can use.
   - Spring doesn't read this yet. It would show it to admins on the AI queue page
     and never order models by it. Two yes-or-no uses could follow, both read from
     the API: skip a model whose `max_input_tokens` can't hold the prompt, and
     leave out `response_format` for a model that doesn't support it.
   - Check: `curl -s -H "Authorization: Bearer $KEY" https://ai.opencodingsociety.com/model_group/info`
5. **State the key's limits:** requests at once, requests per minute and tokens
   per minute.
   - Spring would size batch work to them. Today it sets no limit and records a
     429 as busy.
   - Check: OCS writes them down, or names an endpoint Spring's key can read them from.
6. **Let a request run as long as Spring waits.** Background work waits up to 900
   seconds per model (`ai.house.timeout-seconds`). A proxy or gateway timeout
   shorter than that turns slow work into a 504.
   - If OCS needs a lower limit, Spring sets `AI_HOUSE_TIMEOUT_SECONDS` to match.
   - Check: a chat completion run with `curl --max-time 900` that needs more than
     60 seconds finishes, rather than stopping with a 504 at a round number such
     as 60 seconds.
7. **Keep error statuses and texts stable, or announce changes.** Spring reads
   these, ignoring case. A content-policy refusal stops the route, whatever its status.

   | Status | Text Spring looks for | What Spring concludes |
   | --- | --- | --- |
   | 502, 503 | Any | No copy of the model is available. |
   | 500 | `APIConnectionError` | The gateway can't reach the model. Any other 500 is an ordinary failure. |
   | 408, 504 | Any | The gateway stopped waiting for the model. |
   | 429 | `No deployments available` or `no healthy deployments` | No copy of the model is running. Any other 429 means busy. |
   | 400, 404 | `Invalid model name`, `model not found` or `model_not_found`; for 404, any text with both `model` and `not found` | The model isn't offered to this key. Any other 400 or 404 is an ordinary failure. |
   | 401, 403 | `not allowed to access model` or `model_access_denied` | The model isn't offered to this key. Any other 401 or 403 means the key was refused. |

   - Check: after a LiteLLM upgrade, compare the answers for a stopped model, a
     busy model and an unknown name with this table.
8. **Publish the LiteLLM version, and announce upgrades.**
   - The texts above were checked against current LiteLLM source, not the
     deployed version.
   - Check: the version is written down, or returned by an endpoint Spring's key can read.
9. **Optional: a stable alias.** OCS could list one alias, such as `ocs-grading`,
   alone on Spring's key and route it to the model of its choice.
   - Spring needs no change; it sees one model.
   - Trade-offs: Spring learns nothing per model, and the alias is a single point
     of failure unless LiteLLM falls back between models inside it. A failed alias
     goes straight to system Gemini.
   - Check: `/v1/models` lists only the alias.

## Proposed evolution: request a capability, not a specific model

**Not implemented.** Spring asks the models listed for its key, and OCS changes
the list to change models. A stable alias already works without a Spring change
if it is listed alone on the key ([request 9](#request-to-ocs-intelligence-describe-the-models-through-the-api)).
The metadata below would also tell OCS what each request is for, so one alias
could serve different work differently. The teams must agree on it before use.

For example, this is a proposed request fragment, not a new default:

```json
{
  "model": "auto",
  "metadata": {
    "purpose": "assessment",
    "interaction": "interactive"
  }
}
```

`metadata` belongs in the JSON body alongside the existing `messages`, not in
an HTTP header. Keep **purpose** (what the work is) separate from **interaction**
(whether someone is waiting):

| Example | `purpose` | `interaction` |
| --- | --- | --- |
| Teacher requests an immediate regrade | `assessment` | `interactive` |
| Queue processes the same submission | `assessment` | `background` |
| Student asks about a code error | `coding` | `interactive` |
| Scheduled code review | `coding` | `background` |
| General conversation | `conversation` | `interactive` |

The feature should supply the purpose explicitly. Do not infer it from student
text or the response format: both a hint and an assessment can be JSON.
OCS could favor low latency for a waiting user and throughput for background
work. Missing or unknown hints should retain the service's normal behavior.
Only send the extension to a service that supports it.

## Moving model fallback without losing provider fallback

1. **Today:** The list for Spring's key sets the House models and their order.
   Spring tries each listed model before system Gemini, then system Groq.
   Individual actions try personal keys first. Dashboard batch regrades and
   similarity scans try all school providers before personal keys. Scheduled
   jobs and server queues never read personal keys.
2. **During rollout:** Try a new model on a separate key and test deployment
   first, or add it at the end of Spring's list. Compare grade validity, teacher
   review, chat quality and latency in the **House models** table and the route
   logs. Move it up the list when it does better. Roll back by restoring the
   key's previous models; Spring follows within 10 minutes.
3. **Target:** OCS handles model failure inside the gateway within the deadline,
   with health-filtered lists or an alias that falls back internally.
   Spring still validates each answer and can try system Gemini, then system
   Groq, on retryable failure. Explicit safety refusals and interruptions stop
   the route. Avoid having both systems retry the same models: if the gateway
   falls back internally, list only the alias.

A replacement House needs only `GET /models` and ordinary chat completions.
The alias and metadata are optional.
