# House AI design: grading first, conversation next

**First prove that OCS Intelligence can grade a submission through Spring.
Then prove it can hold a useful conversation.** Both use the existing API.
Neither milestone needs a new request field, a new model alias or a change
to provider order.

This is the design and acceptance plan for the Spring and OCS Intelligence
teams. The [House architecture guide](ai-house-model-architecture.md) describes
the client as it runs today. A successful cloud fallback keeps a feature working,
but it does **not** demonstrate that House is ready.

## The boundary between the teams

Spring describes the work and decides whether the answer is usable.
OCS Intelligence, at `ai.opencodingsociety.com`, decides how to serve it.
`house` is Spring's name for the shared provider, not a particular model or GPU.

| Decision | Spring | OCS Intelligence |
| --- | --- | --- |
| Who may ask? | Authenticate the user, check permissions and choose the permitted credentials. | Authenticate the service request and enforce service limits. |
| What is the task? | Supply instructions, relevant evidence or conversation history, and the required answer format. | Return an answer in that format or an explicit error. |
| How is it served? | Call one public API within a time budget. | Manage model versions, serving software, GPUs, memory, capacity and load balancing. |
| What happens on failure? | Validate the answer and decide whether another provider may try. | In the target design, retry or switch internal models within the request budget. |
| Who acts on the answer? | Apply business rules, persist a grade or return a reply to the user. | Never write a grade or decide permissions, overrides or assignment state. |

**The test of independence:** OCS should be able to replace its models and
hardware without a Spring release. Another team should be able to implement
the same API and [replace House](ai-house-model-architecture.md#replace-ocs-with-your-own-house)
through configuration, without adding a Java client or a server-specific preset.

## Milestone 1: grade a submission with House

Use the existing `model` and `messages` request. Spring sends a rubric,
the submission evidence and the component IDs. House returns an assessment,
not a final gradebook entry.

### First end-to-end check

1. **OCS team:** Confirm the configured service key can both list the published
   IDs with `GET /models` and generate with `POST /chat/completions`. Paths are
   relative to the API base. Return a complete, non-streaming answer as a string
   in `choices[0].message.content`. For grading, that string contains the
   [assessment JSON](ai-model-architecture.md#what-grading-hub-expects-from-ocs-intelligence).
2. **Spring admin:** Set `AI_HOUSE_API_KEY` on a test deployment and restart it.
   Check **AI queue > Night grading** for saved settings that override the
   [defaults](../src/main/resources/application.properties). Use **Test connection**
   and **Send test prompt**. These establish connectivity and generation, not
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
| Weighted submission with a deliberately missing requirement | House accounts for every component once. Spring checks `0 <= earned <= attempted <= 1`, applies its weights and enforces the [six-band policy](grading-architecture.md#ai-scoring-policy). A teacher compares the rationale and next step with the evidence. |
| Same work through the background queue | The route reports `mode=system` and `served by=house`. No personal keys are used. Check the recorded revision and outcome, not just queue completion. |
| A manual override, a newer revision or a closed assignment | The override remains effective; a stale or closed submission receives no new grade from the old request. |
| Malformed or truncated assessment, or an unavailable endpoint | In an isolated test, verify the invalid answer is never recorded. An eligible fallback can supply one valid result. If none succeeds, the submission stays saved. |

Track House acceptance separately from total grading success. Record the task,
provider, elapsed time and outcome, not credentials, prompts or student work.
Review failures against the [route diagnostics](ai-model-architecture.md#trace-an-attempt)
before changing models or timeouts.

## Milestone 2: conversation

Use the same endpoint and authentication. Spring sends the helper's instructions,
recent turns and the current question. House returns conversational text, not
assessment JSON. Spring remains responsible for the context and teaching rules;
the service does not need to retain a student's conversation between calls.

1. Run **Station Helper chat** in [cspathway.http](../api/cspathway.http) with
   a test account without personal keys. Ask a follow-up that depends on the
   first answer and include the previous turns in `history`.
2. Try the [GameBuilder Build Helper](../api/gamebuilder.http). Check that the
   reply explains the supplied error and gives a useful next step without
   writing the student's whole solution.
3. Require `task=chat` and `result=served by=house` for each successful House
   turn. Check the returned `answer` for relevance, continuity and responsiveness.
   Test a provider outage separately to confirm fallback still works.

Do not use a successful background grade as a latency test. Today's interactive
House budget is 15 seconds for grading and 30 seconds for chat, shared across
attempts. A long background timeout cannot extend it. See
[request budgets](ai-model-architecture.md#where-the-clients-differ).

## Proposed evolution: request a capability, not a specific model

**Not implemented.** Today Spring requests a configured primary model ID and
can try a backup ID at the same endpoint. Once OCS supports a stable public
alias, Spring could request that alias and let OCS choose and replace the
underlying models. The teams must agree on the alias and metadata before use.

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

1. **Today:** Keep the configured IDs and Spring's existing retries while
   validating both milestones. Individual actions try personal keys first.
   Dashboard batch regrades and similarity scans try all school providers before
   personal keys. Scheduled jobs and server queues never read personal keys.
2. **During rollout:** OCS publishes the stable alias alongside the existing IDs.
   Test it on a separate deployment with one ID and no Spring-side backup.
   Compare grade validity, teacher review, chat quality and latency against
   the current configuration. Restore the previous IDs if results regress.
3. **Target:** OCS handles model failure internally within the deadline.
   Spring still validates the result and can try system Gemini, then system
   Groq, on retryable failure. Explicit safety refusals and interruptions stop
   the route. Avoid having both systems retry the same model sequence.

The alias and metadata are optional for a replacement House. A compatible
service that accepts its own model ID and ordinary chat completions should
continue to work without either extension.
