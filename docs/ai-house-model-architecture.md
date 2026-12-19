# Spring as a client of OCS Intelligence

**Spring asks for an answer. OCS Intelligence decides how to serve the request.**
Spring calls the HTTPS API at `ai.opencodingsociety.com`. In Spring's code and
logs, `house` is the name for this shared AI provider.

For the joint rollout and acceptance checks, see the
[House AI design: grading first, conversation next](ai-house-model-design.md).

```text
Spring (client)                         OCS Intelligence (service)
                 -- model ID + messages -->
                 <-- answer or error ------
```

## What each team owns

| Spring team | OCS Intelligence team |
| --- | --- |
| Decide when to call the service and what answer the feature needs. | Publish the model IDs and API that Spring can use. |
| Send an authenticated request for a model ID. | Choose the machines, GPUs, serving software and capacity to handle it. |
| Validate the answer and decide whether to retry or use another provider. | Return the answer or an API error without requiring Spring to know which machine handled the request. |

For example, the OCS team can move a model to a different GPU or change the
serving software. **Spring needs no change** as long as the endpoint, model ID
and API behavior stay the same.

## What crosses the API

[AiHouseModelClient](../src/main/java/com/open/spring/mvc/aiconnections/AiHouseModelClient.java)
uses two paths relative to the configured API base:

- `GET /models` lists the model IDs available to the client. The admin page uses
  this for **Test connection**. Spring does not query the hardware behind an ID.
- `POST /chat/completions` sends `model` and `messages` and reads the answer
  from `choices[0].message.content`. **Send test prompt** checks this call.

Spring currently requests the primary model ID first. On a retryable failure,
it can request a backup ID **at the same endpoint**. Both requests leave resource
selection to OCS Intelligence. If the endpoint is unreachable, Spring's
[provider fallback](ai-model-architecture.md#which-model-runs-first) can continue
to Gemini or Groq instead.

## What to configure in Spring

With the defaults, set only `AI_HOUSE_API_KEY` in the [Spring environment](../README.md#ai-service-keys)
and restart or redeploy. [application.properties](../src/main/resources/application.properties)
defines the API base (`ai.house.ocs.url`) and requested IDs (`ai.house.ocs.models`).
Saved admin settings take precedence. If the OCS team changes a public model ID,
follow the [model rollout steps](ai-model-architecture.md#roll-out-a-new-ocs-model-without-changing-java).

## Replace OCS with your own House

Implement the same API described above. Spring does not need a new client or
preset for each serving technology. On a deployment with no saved overrides,
set these values in `.env` and restart Spring:

```dotenv
AI_HOUSE_URL=https://your-house.example/v1
AI_HOUSE_MODELS=your-model-id
```

Leave `AI_HOUSE_PRESET` unset: providing the URL selects `CUSTOM`. Use a model
ID your service lists, or `primary,backup` for two IDs. To switch back to OCS,
remove the overrides, restore the OCS key and restart.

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
