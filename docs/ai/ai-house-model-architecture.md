# Spring as a client of OCS Intelligence
How Spring calls OCS Intelligence, the shared house AI provider, and which team owns each part of a request.
- permalink: /spring/ai/house-model-architecture/

**Spring asks for an answer. OCS Intelligence decides how to serve the request.**
Spring calls the HTTPS API at `ai.opencodingsociety.com`. In Spring's code and
logs, `house` is the name for this shared AI provider.

For the joint rollout and acceptance checks, see the
[House AI design: grading first, conversation next](ai-house-model-design.md).

```text
Spring (client)                         OCS Intelligence (service)
                 -- GET /models ----------->
                 <-- models for this key ---
                 -- model + messages ------>
                 <-- answer or error -------
```

## What each team owns

| Spring team | OCS Intelligence team |
| --- | --- |
| Decide when to call the service and what answer the feature needs. | Publish the API, and list the models Spring may use for its key in the order to try them. |
| Ask the listed models in order, and learn which ones answer. | Choose the machines, GPUs, serving software and capacity for each model. |
| Validate the answer and decide whether to try the next model or another provider. | Return the answer or an API error without requiring Spring to know which machine handled the request. |

For example, the OCS team can move a model to a different GPU, change the
serving software, or add, remove or reorder the models on Spring's key.
**Spring needs no change** as long as the endpoint and API behavior stay the same.

## What crosses the API

[AiHouseModelClient](../../src/main/java/com/open/spring/mvc/aiconnections/AiHouseModelClient.java)
uses two paths relative to the configured API base, sent by
[AiHouseHttp](../../src/main/java/com/open/spring/mvc/aiconnections/AiHouseHttp.java):

- `GET /models` lists the models available to Spring's key. Spring asks only the
  listed models, in the listed order. **Test connection** on the admin page reads
  this list. Spring does not query the hardware behind a model.
- `POST /chat/completions` sends `model` and `messages` and reads the answer
  from `choices[0].message.content`. **Send test prompt** checks this call.

If no listed model can answer, Spring's
[provider fallback](ai-model-architecture.md#which-model-runs-first) continues
to Gemini, then Groq.

## Which model answers

Spring asks the listed models one at a time, in the server's order, until one
gives an answer the feature accepts.
[AiHouseModelRoster](../../src/main/java/com/open/spring/mvc/aiconnections/AiHouseModelRoster.java)
learns from each result. The last column says whether the result counts toward
taking House out of service, which happens when every listed model fails in a
counted way.

| Result | What happens to the model | Counted |
| --- | --- | --- |
| A usable answer | Its time is recorded and it returns to its listed place. House's failures clear. | No |
| No copy running or reachable: 502, 503, or the gateway's 429 or 500 saying so | Tried last for 10, 20, 40, 80, 160, then 240 minutes | Yes |
| Background work waited the full timeout, or the gateway answered 408 or 504 | Tried last for 60, 120, then 240 minutes | Yes |
| Not offered to this key, such as 400 "Invalid model name" | Left out until the list is read again | Yes |
| An unusable answer: empty, not JSON, or failing the feature's checks | Tried last for 10 minutes, doubling up to 240 | No |
| Any other 5xx | Tried last for 10 minutes, doubling up to 240 | No |
| Busy: any other 429 | Recorded; it keeps its place | No |
| A waiting user's time ran out | Recorded as too slow; it keeps its place, since it may suit background work | No |
| Any other failure, which may be the request's own | Recorded; it keeps its place | No |

[AiHouseFailure](../../src/main/java/com/open/spring/mvc/aiconnections/AiHouseFailure.java)
reads each status together with the error text, because LiteLLM uses one status
for different problems: a 429 can mean busy or no copy running, and a 400 can
mean a bad request or a model the key can't use. The texts it looks for are
listed in
[request 7 to OCS](ai-house-model-design.md#request-to-ocs-intelligence-describe-the-models-through-the-api).
A status it doesn't classify, such as a plain 400, is an ordinary failure.

- **A refused connection** takes House out at once without asking the other
  models, because they all sit behind it.
- **A refused key** (401 or 403 without the model-access text) fails House at
  once and leaves it in service, because only an admin can fix it.
- **A content-policy refusal** stops the whole route, as it does for Gemini and Groq.
- **Repeated failures** lengthen a model's time at the end only while it isn't
  already there, so requests failing together don't push it back for hours.
- **Speed** is shown but never changes the order. OCS sets the order.

**Time.** A waiting user's budget, 15 seconds for grading and 30 for chat, is
shared by every model and the JSON-mode retry. When it runs out Spring stops
asking, and that never takes House out. Background work waits up to
`ai.house.timeout-seconds` (900) for each model. After one model times out,
each remaining model must first return one token within the check timeout (60
seconds) before it gets the work. A busy model, or a check that fails for an
ordinary reason, still gets the work. A hung server therefore costs one full
timeout and short checks, not a full timeout per model.

**The list.** Spring reads the list on first use, then again when a request
finds the last read at least `ai.house.models-refresh-minutes` (10) old. An
admin save, reset or test prompt makes the next request read it again, and each
check while House is out of service reads it too. Spring accepts OpenAI-style
`data[].id` and Ollama-style `models[].name`. A waiting user's list read gets at
most 10 seconds of their budget; background work's gets the check timeout. When
the read fails:

- A refused connection, 502 or 503 takes House out as unreachable.
- A 408 or 504, or a background read that timed out, takes it out as not responding.
- Anything else keeps the last list until the next refresh. With no list, or a
  refused key, the request fails as an ordinary failure and the router moves on.
- A list that is read but empty takes House out as **No models listed**.

**What admins see.** The **House models** table on **AI queue > Night grading**
shows each listed model in try order, with its answers, average time, failures,
busy count, last result and how long it stays at the end. What Spring learns is
kept in memory. It is cleared on restart or when the server URL changes, and a
model no longer listed is forgotten. See the
[limitations](ai-house-model-design.md#limitations).

## When the server is down

[AiHouseHealth](../../src/main/java/com/open/spring/mvc/aiconnections/AiHouseHealth.java)
works like a phone that has lost signal. When the server is found down, it is
taken out of service. Real work skips it (`house:server_unreachable`,
`house:server_not_responding` or `house:no_models_listed`) and goes to Gemini,
then Groq. Meanwhile a check on its own thread (`house-model-check`) reads the
list again and asks each listed model for one token, on a widening schedule. The
first model that answers, or is busy, passes the check. Real work never waits on
a check, so an outage costs one long wait, not one per submission.

| Found | Trouble | First wait |
| --- | --- | --- |
| A refused or failed connection. Every listed model failed in a counted way, none by timing out. The list read got 502 or 503, or the gateway's 429 or 500 saying no copy runs or can be reached. | Unreachable | 10 minutes |
| Every listed model failed in a counted way, at least one by timing out. The list read got 408 or 504, or background work waited the full check timeout for it. | Not responding | 60 minutes |
| The list is empty, or every listed model was refused as not offered to the key. | No models listed | 10 minutes |

"Counted" refers to the last column of the table in
[Which model answers](#which-model-answers).

Each failure, including a failed check, is counted and doubles the wait, up to
4 hours: unreachable or no models listed 10, 20, 40, 80, 160, then 240 minutes;
not responding 60, 120, then 240. A failed check records the trouble it found
when that shows the server down. A refused key or an ordinary error keeps the
previous trouble. A passed check returns the server to service with its failures
still counted. If the next real work fails again, the server waits longer than
last time. The count clears only when real work gets a usable answer, or when an
admin saves settings, resets them or sends a test prompt on **AI queue → Night
grading**. After an OCS upgrade, an admin can therefore send a test prompt to
bring it back at once.

These don't take the server out of service:
- A waiting user's time running out. Big work can outlast its 15-second budget on a healthy server.
- A refused key (401 or 403). Each request moves on to the next provider until an admin fixes the key.
- A model that is busy, gives an unusable answer, drops the connection or returns
  an ordinary HTTP error such as 500. If one listed model fails this way, House stays in service.
- A request that started before the server left service, or before a check passed.

| Setting | Default |
| --- | --- |
| `ai.house.timeout-seconds` (`AI_HOUSE_TIMEOUT_SECONDS`): how long background work waits for each model | 900 |
| `ai.house.models-refresh-minutes` (`AI_HOUSE_MODELS_REFRESH_MINUTES`): how old the list may get before a request reads it again | 10 |
| `ai.house.health.unreachable-minutes` (`AI_HOUSE_UNREACHABLE_MINUTES`) | 10 |
| `ai.house.health.not-responding-minutes` (`AI_HOUSE_NOT_RESPONDING_MINUTES`) | 60 |
| `ai.house.health.longest-wait-minutes` (`AI_HOUSE_LONGEST_WAIT_MINUTES`) | 240 |
| `ai.house.health.check-timeout-seconds`: each check's requests, background work's list read, and the one-token check after a timeout | 60 |
| `ai.house.health.tick-ms` (how often Spring looks for a due check) | 60000 |

The AI queue page shows **Unreachable**, **Not responding** or **No models
listed** and the next check time while the server is out of service. After it
returns, the page shows how many failures are still counted ("recovering after 2
failures"). Health and the **House models** table are kept in memory, so
restarting Spring returns the server to service and forgets what it learned
about the models.

## What to configure in Spring

With the defaults, set only `AI_HOUSE_API_KEY` in the [Spring environment](../../README.md#ai-service-keys)
and restart or redeploy. [application.properties](../../src/main/resources/application.properties)
defines the API base (`ai.house.ocs.url`). Spring names no models: to change
which models Spring uses, or their order, change the models on Spring's key at
OCS. Spring follows when it next reads the list; see the
[model rollout steps](ai-model-architecture.md#roll-out-a-new-ocs-model-without-changing-java).
Saved admin settings (preset, URL, key and timeout) take precedence over the
environment. The retired settings `ai.house.models`, `ai.house.ocs.models` and
`AI_HOUSE_MODELS` are ignored, and Spring logs a warning at startup if one is set.

## Replace OCS with your own House

Implement the same two paths described above. `GET /models` must list the models
Spring may use, in the order to try them. Spring reads the OpenAI-style
`data[].id`, and also Ollama-style `models[].name`. Return the error statuses and
texts in [request 7 to OCS](ai-house-model-design.md#request-to-ocs-intelligence-describe-the-models-through-the-api)
so Spring can tell a missing model from a down server; any other error counts
as an ordinary failure. Spring does not need a new client or preset for each
serving technology. On a deployment with no saved overrides, set the URL in
`.env` and restart Spring:

```dotenv
AI_HOUSE_URL=https://your-house.example/v1
```

Leave `AI_HOUSE_PRESET` unset: providing the URL selects `CUSTOM`. To use fewer
models, or another order, change what your service lists for Spring's key. To
switch back to OCS, remove the overrides, restore the OCS key and restart.

**Use only the key intended for the destination.** Spring shares one house key
across presets, including when the admin page lists models. Before switching,
replace or remove the old `AI_HOUSE_API_KEY` and check for a saved key or URL
in **AI queue > Night grading**. A keyless service needs neither a saved key
nor an environment key.

**Deprecated:** The Ollama, vLLM and llama.cpp presets still work for existing
deployments. Do not use them for new integrations. Their `localhost` addresses
refer to Spring's machine or container, not to OCS infrastructure or fallbacks.

## Proposal: describe the request purpose

Spring does not send purpose metadata today. The
[proposed request format](ai-house-model-design.md#proposed-evolution-request-a-capability-not-a-specific-model)
separates the purpose of the work from whether someone is waiting for the answer.
