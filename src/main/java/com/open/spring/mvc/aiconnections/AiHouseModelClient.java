package com.open.spring.mvc.aiconnections;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Calls the self-hosted models (Qwen, Gemma) through the OpenAI-compatible chat API that Ollama,
 * vLLM and llama.cpp all serve. Settings come
 * from {@link AiHouseSettingsRepository} on every call. When the server is down (no connection, a
 * 502/503/504 gateway, or background work waiting its full timeout), {@link AiHouseHealth} takes it
 * out of service: real work skips it and a one-token check looks for it again on a widening
 * schedule, so a dead or hung GPU box costs one long wait, not one per submission. Failures carry
 * application messages only, never a provider body or key.
 */
@Service
public class AiHouseModelClient {
    private static final Logger logger = LoggerFactory.getLogger(AiHouseModelClient.class);
    private static final Duration LIST_TIMEOUT = Duration.ofSeconds(10);

    /** A model's answer and which model gave it. */
    public record Reply(String model, String text) {
    }

    /** The models a server lists, for the settings dropdowns. */
    public record ModelList(List<String> models, long elapsedMs) {
    }

    private final AiHouseSettingsRepository settings;
    private final ObjectMapper mapper;
    private final HttpClient http;
    private final AiHouseHealth health;
    private Clock clock = Clock.systemUTC();

    @Autowired
    public AiHouseModelClient(AiHouseSettingsRepository settings, ObjectMapper mapper,
            @Value("${ai.house.health.unreachable-minutes:10}") long unreachableMinutes,
            @Value("${ai.house.health.not-responding-minutes:60}") long notRespondingMinutes,
            @Value("${ai.house.health.longest-wait-minutes:240}") long longestWaitMinutes,
            @Value("${ai.house.health.check-timeout-seconds:60}") long checkTimeoutSeconds) {
        this(settings, mapper, defaultHttp(), new AiHouseHealth.Schedule(Duration.ofMinutes(unreachableMinutes),
                Duration.ofMinutes(notRespondingMinutes), Duration.ofMinutes(longestWaitMinutes),
                Duration.ofSeconds(checkTimeoutSeconds)));
    }

    AiHouseModelClient(AiHouseSettingsRepository settings, ObjectMapper mapper) {
        this(settings, mapper, defaultHttp());
    }

    AiHouseModelClient(AiHouseSettingsRepository settings, ObjectMapper mapper, HttpClient http) {
        this(settings, mapper, http, AiHouseHealth.Schedule.DEFAULT);
    }

    AiHouseModelClient(AiHouseSettingsRepository settings, ObjectMapper mapper, HttpClient http,
            AiHouseHealth.Schedule schedule) {
        this.settings = settings; this.mapper = mapper; this.http = http;
        this.health = new AiHouseHealth(schedule, clock);
    }

    private static HttpClient defaultHttp() {
        // Redirects are not followed (the default), so an admin-entered URL can't bounce elsewhere.
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    void setClock(Clock clock) {
        this.clock = clock;
        health.setClock(clock);
    }

    /** A server, primary model and any required credential are configured. */
    public boolean isConfigured() {
        var current = settings.current();
        return current.modelConfigured() && !current.keyMissing();
    }

    public boolean keyMissing() {
        return settings.current().keyMissing();
    }

    /** Configured, and in service (not waiting for a check after it was found down). */
    public boolean isAvailable() {
        return isConfigured() && health.inService();
    }

    /** Puts the server back in service with no strikes (after an admin saves settings or tests the model). */
    public void resetBreaker() {
        health.reset();
    }

    /** When the out-of-service server will be checked again, or null while it is in service. */
    public Instant downUntil() {
        return health.nextCheckAt();
    }

    /** Why the server is out of service, or null while it is in service. */
    public AiHouseHealth.Trouble trouble() {
        return health.trouble();
    }

    /** The server's service state for the AI queue page. */
    public AiHouseHealth.Snapshot health() {
        return health.snapshot();
    }

    /** The admin's test prompt checks the configured server only, with its configured timeout. */
    public Reply generate(String prompt) {
        return generate(AiPrompt.json(prompt), false, Function.identity());
    }

    /**
     * A waiting user has one time budget across the primary, backup and JSON-mode retry. Running out
     * of it doesn't take the server out of service; background work timing out does, because it
     * already waited the full configured timeout.
     */
    public <T> T generate(AiPrompt prompt, boolean interactive, Function<Reply, T> readAnswer) {
        AiHouseSettingsRepository.HouseSettings current = settings.current();
        if (!current.modelConfigured()) {
            throw new AiProviderFailure(true, "No house model is configured.");
        }
        long period = health.period();
        if (!health.inService()) {
            throw new AiProviderFailure(true, "The house model server is out of service; it will be checked again later.");
        }
        Instant deadline = interactive ? clock.instant().plus(prompt.timeout()) : null;
        String key = settings.apiKey();
        if (current.preset().requiresKey() && (key == null || key.isBlank())) {
            throw new AiProviderFailure(true, "OCS Intelligence requires an API key.");
        }
        AiProviderFailure last = null;
        for (String model : current.models()) {
            long started = System.nanoTime();
            try {
                String text = chat(current, key, model, prompt, prompt.json(), deadline);
                health.answered();
                T answer = readAnswer.apply(new Reply(model, text));
                logger.info("House model answered model={} elapsedMs={}", model, (System.nanoTime() - started) / 1_000_000);
                return answer;
            } catch (ServerDown e) {
                if (interactive && e.timedOut()) {
                    logger.warn("House model passed the interactive time limit model={} elapsedMs={}", model,
                            (System.nanoTime() - started) / 1_000_000);
                    last = e;
                    continue;
                }
                // The backup runs on the same server, so trying it would only wait again.
                health.failed(period, e.trouble());
                logger.warn("House model server {} model={} elapsedMs={}; out of service until a check at {}",
                        e.trouble().reason(), model, (System.nanoTime() - started) / 1_000_000, health.nextCheckAt());
                throw e;
            } catch (AiProviderFailure e) {
                if (!e.isOperational()) throw e;
                logger.warn("House model failed model={} httpStatus={} elapsedMs={}", model, e.getHttpStatus(),
                        (System.nanoTime() - started) / 1_000_000);
                last = e;
            }
        }
        throw last;
    }

    /**
     * Every tick, while the server is out of service and its check is due, asks each model for one
     * token with a short timeout. Real work never waits on this. It shares Spring's scheduler
     * thread, which the check timeout keeps it from holding for long.
     */
    @Scheduled(initialDelayString = "${ai.house.health.tick-ms:60000}", fixedDelayString = "${ai.house.health.tick-ms:60000}")
    public void checkIfDue() {
        OptionalLong period = health.dueCheck();
        if (period.isEmpty()) {
            return;
        }
        AiHouseHealth.Trouble before = health.trouble();
        long started = System.nanoTime();
        try {
            AiHouseSettingsRepository.HouseSettings current = settings.current();
            if (!current.modelConfigured() || current.keyMissing()) {
                return; // Saving settings puts the server back in service anyway.
            }
            String model = answeringModel(current, settings.apiKey());
            health.checkPassed(period.getAsLong());
            logger.info("House model check passed model={} elapsedMs={}; back in service with strikes={}", model,
                    (System.nanoTime() - started) / 1_000_000, health.snapshot().strikes());
        } catch (ServerDown e) {
            health.checkFailed(period.getAsLong(), e.trouble());
            logger.warn("House model check failed reason={} elapsedMs={}; next check at {}", e.trouble().reason(),
                    (System.nanoTime() - started) / 1_000_000, health.nextCheckAt());
        } catch (RuntimeException e) {
            // It answered but can't serve (a refused key, a missing model): stay out for the same trouble.
            health.checkFailed(period.getAsLong(), before);
            logger.warn("House model check failed httpStatus={} elapsedMs={}; next check at {}",
                    e instanceof AiProviderFailure failure ? failure.getHttpStatus() : 0,
                    (System.nanoTime() - started) / 1_000_000, health.nextCheckAt());
        }
    }

    /** The first model that returns one token, or the failure of the last. */
    private String answeringModel(AiHouseSettingsRepository.HouseSettings current, String key) {
        RuntimeException last = null;
        for (String model : current.models()) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("messages", List.of(Map.of("role", "user", "content", "Reply with OK.")));
            body.put("max_tokens", 1);
            body.put("temperature", 0);
            body.put("stream", false);
            try {
                send(current.baseUrl() + "/chat/completions", key, body, health.schedule().checkTimeout());
                return model;
            } catch (ServerDown e) {
                throw e;
            } catch (AiProviderFailure e) {
                last = e;
            }
        }
        throw last == null ? new AiProviderFailure(true, "No house model is configured.") : last;
    }

    /** Lists the models a server offers ({@code GET {url}/models}). For the admin's Test connection. */
    public ModelList listModels(String baseUrl, String apiKey) {
        if (!AiHouseSettingsRepository.isHttpUrl(baseUrl)) {
            throw new AiProviderFailure(false, "The server URL must start with http:// or https://.");
        }
        String key = apiKey == null || apiKey.isBlank() ? settings.apiKey() : apiKey.trim();
        long started = System.nanoTime();
        JsonNode body = send(trimSlash(baseUrl) + "/models", key, null, LIST_TIMEOUT);
        List<String> models = new ArrayList<>();
        body.path("data").forEach(model -> addModel(models, model.path("id").asText("")));
        body.path("models").forEach(model -> addModel(models, model.path("name").asText(model.path("model").asText(""))));
        return new ModelList(models, (System.nanoTime() - started) / 1_000_000);
    }

    private static void addModel(List<String> models, String id) {
        if (!id.isBlank() && !models.contains(id)) {
            models.add(id);
        }
    }

    private String chat(AiHouseSettingsRepository.HouseSettings current, String key, String model, AiPrompt prompt,
            boolean jsonMode, Instant deadline) {
        Duration timeout = Duration.ofSeconds(current.timeoutSeconds());
        if (deadline != null) {
            Duration remaining = Duration.between(clock.instant(), deadline);
            if (remaining.isZero() || remaining.isNegative()) {
                throw new AiProviderFailure(true, "The house model exceeded its interactive time limit.");
            }
            if (remaining.compareTo(timeout) < 0) timeout = remaining;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", prompt.messages(prompt.instruction()));
        body.put("temperature", prompt.houseTemperature());
        body.put("stream", false);
        if (jsonMode) {
            body.put("response_format", Map.of("type", "json_object"));
        }
        JsonNode response;
        try {
            response = send(current.baseUrl() + "/chat/completions", key, body, timeout);
        } catch (AiProviderFailure.RejectedRequest e) {
            if (jsonMode && (e.getHttpStatus() == 400 || e.isOperational())) {
                // Some servers or models don't support response_format; the prompt already asks for JSON.
                return chat(current, key, model, prompt, false, deadline);
            }
            throw new AiProviderFailure(true, "The house model could not handle the request.", e.getHttpStatus());
        }
        return AiAnswer.chatText(response);
    }

    private JsonNode send(String url, String key, Map<String, Object> body, Duration timeout) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                    .header("Accept", "application/json");
            if (key != null && !key.isBlank()) {
                request.header("Authorization", "Bearer " + key);
            }
            if (body == null) {
                request.GET();
            } else {
                request.header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
            }
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status == 502 || status == 503) {
                throw new ServerDown(AiHouseHealth.Trouble.UNREACHABLE, false,
                        "The house model server is unavailable (HTTP " + status + ").", status);
            }
            if (status == 504) {
                throw new ServerDown(AiHouseHealth.Trouble.NOT_RESPONDING, false,
                        "The house model server's gateway timed out (HTTP 504).", status);
            }
            if (status < 200 || status >= 300) {
                throw AiProviderFailure.httpError(mapper, status, response.body(), false);
            }
            JsonNode result = mapper.readTree(response.body());
            if (result == null || !result.isObject()) {
                throw new AiProviderFailure.InvalidAnswer("The house model returned an invalid response.");
            }
            return result;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiProviderFailure(false, "House model request was interrupted.");
        } catch (ConnectException | HttpConnectTimeoutException e) {
            throw unreachable();
        } catch (HttpTimeoutException e) {
            throw new ServerDown(AiHouseHealth.Trouble.NOT_RESPONDING, true, "The house model timed out.", 0);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new AiProviderFailure.InvalidAnswer("The house model returned an invalid response.");
        } catch (IOException e) {
            if (e.getCause() instanceof ConnectException) {
                throw unreachable();
            }
            throw new AiProviderFailure(true, "The house model connection dropped.");
        } catch (IllegalArgumentException e) {
            throw new AiProviderFailure(true, "The house model configuration or credential is invalid.");
        }
    }

    private static String trimSlash(String url) {
        String value = url.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static ServerDown unreachable() {
        return new ServerDown(AiHouseHealth.Trouble.UNREACHABLE, false, "The house model server could not be reached.", 0);
    }

    /** The server is down: unreachable, behind a failing gateway, or silent until a timeout. */
    static final class ServerDown extends AiProviderFailure {
        private final AiHouseHealth.Trouble trouble;
        private final boolean timedOut;

        ServerDown(AiHouseHealth.Trouble trouble, boolean timedOut, String message, int httpStatus) {
            super(true, message, httpStatus);
            this.trouble = trouble;
            this.timedOut = timedOut;
        }

        AiHouseHealth.Trouble trouble() {
            return trouble;
        }

        /** Our own request timeout passed, as opposed to a refused connection or a gateway error. */
        boolean timedOut() {
            return timedOut;
        }
    }
}
