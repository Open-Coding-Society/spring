package com.open.spring.mvc.aiconnections;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;

/**
 * Calls the house models through the OpenAI-compatible API that OCS Intelligence's LiteLLM gateway,
 * Ollama, vLLM and llama.cpp all serve. Settings come from {@link AiHouseSettingsRepository} on every
 * call; each HTTP request is {@link AiHouseHttp}'s.
 *
 * Spring configures no model names. The server's list for this key (GET /models), read again every
 * ai.house.models-refresh-minutes, decides which models are asked and in what order, so the server's
 * operator chooses models by scoping the key. {@link AiHouseModelRoster} learns which listed models
 * answer: one that fails moves to the end of the order for a while and is still tried last.
 *
 * Every listed model is tried before the server counts as down. A model the server says it doesn't
 * offer is left out until the list is read again; a busy model or an ordinary failure moves on to the
 * next model. A refused connection takes the server out of service at once, because every model sits
 * behind it. Otherwise the server is taken out only when the list can't be read or every model was
 * unavailable, timed out or not offered. A refused key fails at once but leaves the server in
 * service, because only an admin can fix it. A waiting user's time limit is shared by every model and
 * the JSON-mode retry, and running out of it never takes the server out.
 *
 * Background work (night grading, batch regrades, similarity checks) waits up to the configured
 * timeout for each model. Once one model has timed out, each remaining model must first return one
 * token within the check timeout, so a hung server costs one full timeout and short checks rather
 * than a full timeout per model.
 *
 * While the server is out of service ({@link AiHouseHealth}), real work skips it, and a check on a
 * thread of its own reads the list and asks each model for one token on a widening schedule. The check
 * never holds Spring's shared scheduler thread, which the batch regrade job runs on.
 *
 * What is learned is kept in memory, and a usable answer means only that it passed the caller's
 * checks. Other limitations are listed in docs/ai/ai-house-model-design.md. Failures carry application
 * messages only, never a provider body or key.
 */
@Service
public class AiHouseModelClient {
    private static final Logger logger = LoggerFactory.getLogger(AiHouseModelClient.class);
    private static final Duration LIST_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration DEFAULT_MODELS_REFRESH = Duration.ofMinutes(10);

    /** A model's answer and which model gave it. */
    public record Reply(String model, String text) {
    }

    /** The models a server offers a key, for the admin's Test connection. */
    public record ModelList(List<String> models, long elapsedMs) {
    }

    /** What one request found so far, to decide whether the whole server is down. */
    private static final class Tally {
        private int down;
        private int unlisted;
        private boolean timedOut;
        private boolean checkFirst;
        private AiProviderFailure last;
    }

    private final AiHouseSettingsRepository settings;
    private final AiHouseHttp server;
    private final AiHouseHealth health;
    private final AiHouseModelRoster roster;
    private final Duration modelsRefresh;
    private final Executor givenChecks;
    private final AtomicBoolean checking = new AtomicBoolean();
    private ExecutorService ownChecks;
    private Clock clock = Clock.systemUTC();

    @Autowired
    public AiHouseModelClient(AiHouseSettingsRepository settings, ObjectMapper mapper,
            @Value("${ai.house.health.unreachable-minutes:10}") long unreachableMinutes,
            @Value("${ai.house.health.not-responding-minutes:60}") long notRespondingMinutes,
            @Value("${ai.house.health.longest-wait-minutes:240}") long longestWaitMinutes,
            @Value("${ai.house.health.check-timeout-seconds:60}") long checkTimeoutSeconds,
            @Value("${ai.house.models-refresh-minutes:10}") long modelsRefreshMinutes) {
        // No executor: checks get a thread of their own, made for the first check.
        this(settings, mapper, AiHouseHttp.defaultClient(), new AiHouseHealth.Schedule(Duration.ofMinutes(unreachableMinutes),
                Duration.ofMinutes(notRespondingMinutes), Duration.ofMinutes(longestWaitMinutes),
                Duration.ofSeconds(checkTimeoutSeconds)), Duration.ofMinutes(modelsRefreshMinutes), null);
    }

    AiHouseModelClient(AiHouseSettingsRepository settings, ObjectMapper mapper) {
        this(settings, mapper, AiHouseHttp.defaultClient());
    }

    AiHouseModelClient(AiHouseSettingsRepository settings, ObjectMapper mapper, HttpClient http) {
        this(settings, mapper, http, AiHouseHealth.Schedule.DEFAULT);
    }

    /** Checks run on the calling thread, so a test sees their result when checkIfDue returns. */
    AiHouseModelClient(AiHouseSettingsRepository settings, ObjectMapper mapper, HttpClient http,
            AiHouseHealth.Schedule schedule) {
        this(settings, mapper, http, schedule, DEFAULT_MODELS_REFRESH, Runnable::run);
    }

    AiHouseModelClient(AiHouseSettingsRepository settings, ObjectMapper mapper, HttpClient http,
            AiHouseHealth.Schedule schedule, Duration modelsRefresh, Executor checks) {
        if (modelsRefresh.isZero() || modelsRefresh.isNegative()) {
            throw new IllegalArgumentException("ai.house.models-refresh-minutes must be positive.");
        }
        this.settings = settings;
        this.server = new AiHouseHttp(mapper, http);
        this.health = new AiHouseHealth(schedule, clock);
        this.roster = new AiHouseModelRoster(schedule, clock);
        this.modelsRefresh = modelsRefresh;
        this.givenChecks = checks;
    }

    void setClock(Clock clock) {
        this.clock = clock;
        health.setClock(clock);
        roster.setClock(clock);
    }

    /** A server is chosen and any key it requires is saved. Which models it offers is its own list. */
    public boolean isConfigured() {
        var current = settings.current();
        return current.serverConfigured() && !current.keyMissing();
    }

    public boolean keyMissing() {
        return settings.current().keyMissing();
    }

    /** Configured, and in service (not waiting for a check after it was found down). */
    public boolean isAvailable() {
        return isConfigured() && health.inService();
    }

    /**
     * Puts the server back in service with no strikes and reads the model list again on next use
     * (after an admin saves settings or tests the model). What was learned about each model is kept;
     * another server URL starts fresh.
     */
    public void resetBreaker() {
        health.reset();
        roster.expire();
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

    /** The listed models in the order they are tried, and what was learned about each, for the AI queue page. */
    public AiHouseModelRoster.Snapshot roster() {
        return roster.snapshot();
    }

    /** The admin's test prompt, under background rules: each model may take the configured timeout. */
    public Reply generate(String prompt) {
        return generate(AiPrompt.json(prompt), false, Function.identity());
    }

    /**
     * Asks the listed models in order until one gives an answer {@code readAnswer} accepts; it throws
     * {@link AiProviderFailure.InvalidAnswer} for one it can't use. A waiting user has one time limit
     * across every model; background work waits up to the configured timeout per model.
     */
    public <T> T generate(AiPrompt prompt, boolean interactive, Function<Reply, T> readAnswer) {
        AiHouseSettingsRepository.HouseSettings current = settings.current();
        if (!current.serverConfigured()) {
            throw new AiProviderFailure(true, "No house model server is configured.");
        }
        long period = health.period();
        if (!health.inService()) {
            throw new AiProviderFailure(true, "The house model server is out of service; it will be checked again later.");
        }
        String key = settings.apiKey();
        if (current.preset().requiresKey() && (key == null || key.isBlank())) {
            throw new AiProviderFailure(true, "OCS Intelligence requires an API key.");
        }
        Instant deadline = interactive ? clock.instant().plus(prompt.timeout()) : null;
        List<String> models = candidates(current, key, period, deadline);
        Tally tally = new Tally();
        for (String model : models) {
            if (deadline != null && !clock.instant().isBefore(deadline)) {
                break;
            }
            if (tally.checkFirst && !worthAsking(current, key, model, period, tally)) {
                continue;
            }
            long started = System.nanoTime();
            try {
                String text = chat(current, key, model, prompt, prompt.json(), deadline);
                T answer = readAnswer.apply(new Reply(model, text));
                long elapsed = elapsedMs(started);
                health.answered();
                roster.answered(model, elapsed);
                logger.info("House model answered model={} elapsedMs={}", model, elapsed);
                return answer;
            } catch (AiProviderFailure.InvalidAnswer e) {
                roster.failed(model, AiHouseModelRoster.Outcome.INVALID_ANSWER);
                logger.warn("House model gave an unusable answer model={} elapsedMs={}", model, elapsedMs(started));
                tally.last = e;
            } catch (AiHouseFailure e) {
                logger.warn("House model failed model={} kind={} httpStatus={} elapsedMs={}", model, e.kind(),
                        e.getHttpStatus(), elapsedMs(started));
                recordFailure(model, e, interactive, period, tally);
            } catch (AiProviderFailure e) {
                if (!e.isOperational()) {
                    throw e;
                }
                roster.failed(model, e.getHttpStatus() >= 500 ? AiHouseModelRoster.Outcome.SERVER_ERROR
                        : AiHouseModelRoster.Outcome.OTHER);
                logger.warn("House model failed model={} httpStatus={} elapsedMs={}", model, e.getHttpStatus(),
                        elapsedMs(started));
                tally.last = e;
            }
        }
        int counted = tally.down + tally.unlisted;
        if (counted > 0 && counted == models.size()) {
            AiHouseHealth.Trouble found = tally.timedOut ? AiHouseHealth.Trouble.NOT_RESPONDING
                    : tally.down > 0 ? AiHouseHealth.Trouble.UNREACHABLE : AiHouseHealth.Trouble.NO_MODELS;
            takeOut(period, found, "every model failed");
            throw tally.down > 0 ? AiHouseFailure.everyModel(found) : AiHouseFailure.noModels();
        }
        throw tally.last != null ? tally.last : AiHouseFailure.outOfTime();
    }

    /** Records what a model's failure says about it and the server; throws when no other model should be asked. */
    private void recordFailure(String model, AiHouseFailure e, boolean interactive, long period, Tally tally) {
        tally.last = e;
        switch (e.kind()) {
            case UNREACHABLE -> {
                takeOut(period, AiHouseHealth.Trouble.UNREACHABLE, "connection failed");
                throw e;
            }
            case KEY_REFUSED -> throw e;
            case NOT_LISTED -> {
                roster.unlisted(model);
                tally.unlisted++;
            }
            case BUSY -> roster.failed(model, AiHouseModelRoster.Outcome.BUSY);
            case TIMED_OUT -> {
                if (interactive) {
                    // The user's time limit, shared with the other models, ran out; the model may suit background work.
                    roster.failed(model, AiHouseModelRoster.Outcome.TOO_SLOW);
                } else {
                    roster.failed(model, AiHouseModelRoster.Outcome.TIMED_OUT);
                    tally.down++;
                    tally.timedOut = true;
                    tally.checkFirst = true;
                }
            }
            case GATEWAY_TIMEOUT -> {
                roster.failed(model, AiHouseModelRoster.Outcome.TIMED_OUT);
                tally.down++;
                tally.timedOut = true;
                tally.checkFirst |= !interactive;
            }
            case UNAVAILABLE, NO_MODELS -> {
                roster.failed(model, AiHouseModelRoster.Outcome.UNAVAILABLE);
                tally.down++;
            }
        }
    }

    /**
     * Background work, after a model timed out: the next model must return one token within the
     * check timeout before it gets the real work. False when the check found it down, not offered or
     * too slow; an ordinary failure or a busy model still gets the work.
     */
    private boolean worthAsking(AiHouseSettingsRepository.HouseSettings current, String key, String model, long period,
            Tally tally) {
        long started = System.nanoTime();
        try {
            server.probe(current.baseUrl(), key, model, health.schedule().checkTimeout());
            return true;
        } catch (AiHouseFailure e) {
            if (e.kind() == AiHouseFailure.Kind.BUSY) {
                return true;
            }
            logger.warn("House model failed its check before real work model={} kind={} httpStatus={} elapsedMs={}",
                    model, e.kind(), e.getHttpStatus(), elapsedMs(started));
            recordFailure(model, e, false, period, tally);
            return false;
        } catch (AiProviderFailure e) {
            // The check's own request was refused, which says nothing about the work; the work decides.
            return true;
        }
    }

    /** The models to ask, in order, reading the server's list when it is due. */
    private List<String> candidates(AiHouseSettingsRepository.HouseSettings current, String key, long period,
            Instant deadline) {
        String baseUrl = current.baseUrl();
        if (roster.needsRefresh(baseUrl, modelsRefresh)) {
            Duration timeout = deadline == null ? health.schedule().checkTimeout() : within(LIST_TIMEOUT, deadline);
            long started = System.nanoTime();
            try {
                List<String> models = server.listModels(baseUrl, key, timeout);
                roster.listed(baseUrl, models);
                logger.info("House model list read models={} elapsedMs={}", models, elapsedMs(started));
            } catch (AiHouseFailure e) {
                switch (e.kind()) {
                    case UNREACHABLE, UNAVAILABLE -> {
                        takeOut(period, AiHouseHealth.Trouble.UNREACHABLE, "model list " + e.kind());
                        throw e;
                    }
                    case GATEWAY_TIMEOUT -> {
                        takeOut(period, AiHouseHealth.Trouble.NOT_RESPONDING, "model list " + e.kind());
                        throw e;
                    }
                    case TIMED_OUT -> {
                        // Background work waited the check timeout for a list; a waiting user's own limit may be short.
                        if (deadline == null) {
                            takeOut(period, AiHouseHealth.Trouble.NOT_RESPONDING, "model list timed out");
                            throw e;
                        }
                        keepPreviousList(baseUrl, e);
                    }
                    default -> keepPreviousList(baseUrl, e);
                }
            } catch (AiProviderFailure e) {
                keepPreviousList(baseUrl, e);
            }
        }
        List<String> order = roster.order(baseUrl);
        if (order.isEmpty()) {
            takeOut(period, AiHouseHealth.Trouble.NO_MODELS, "no models listed");
            throw AiHouseFailure.noModels();
        }
        return order;
    }

    /**
     * A failed list read keeps the known list until the next refresh is due. With none known, or a
     * refused key, the request fails, but never as the prompt's fault: the router still tries the next
     * provider.
     */
    private void keepPreviousList(String baseUrl, AiProviderFailure e) {
        if (Thread.currentThread().isInterrupted()) {
            throw e;
        }
        boolean keyRefused = e instanceof AiHouseFailure house && house.kind() == AiHouseFailure.Kind.KEY_REFUSED;
        if (keyRefused || !roster.hasList(baseUrl)) {
            throw e.isOperational() ? e
                    : new AiProviderFailure(true, "The house model list could not be read.", e.getHttpStatus());
        }
        roster.keptList();
        logger.warn("House model list could not be read httpStatus={}; keeping the last list", e.getHttpStatus());
    }

    /**
     * Every tick, while the server is out of service and its check is due, starts the check on its
     * own thread. A check still running at the next tick isn't started again: a failed check keeps
     * the period, so two would add two strikes.
     */
    @Scheduled(initialDelayString = "${ai.house.health.tick-ms:60000}", fixedDelayString = "${ai.house.health.tick-ms:60000}")
    public void checkIfDue() {
        OptionalLong period = health.dueCheck();
        if (period.isEmpty() || !checking.compareAndSet(false, true)) {
            return;
        }
        try {
            checks().execute(() -> {
                try {
                    runCheck(period.getAsLong());
                } finally {
                    checking.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            checking.set(false); // Shutting down.
        }
    }

    private synchronized Executor checks() {
        if (givenChecks != null) {
            return givenChecks;
        }
        if (ownChecks == null) {
            ownChecks = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "house-model-check");
                thread.setDaemon(true);
                return thread;
            });
        }
        return ownChecks;
    }

    @PreDestroy
    public synchronized void stop() {
        if (ownChecks != null) {
            ownChecks.shutdownNow();
        }
    }

    private void runCheck(long period) {
        AiHouseHealth.Trouble before = health.trouble();
        if (before == null) {
            return; // Back in service meanwhile.
        }
        AiHouseSettingsRepository.HouseSettings current = settings.current();
        if (!current.serverConfigured() || current.keyMissing()) {
            return; // Saving settings puts the server back in service anyway.
        }
        long started = System.nanoTime();
        try {
            String model = answeringModel(current, settings.apiKey());
            health.checkPassed(period);
            logger.info("House model check passed model={} elapsedMs={}; back in service with strikes={}", model,
                    elapsedMs(started), health.snapshot().strikes());
        } catch (RuntimeException e) {
            // A failure that doesn't show the server down (a refused key, an ordinary error) keeps the trouble it had.
            AiHouseHealth.Trouble found = e instanceof AiHouseFailure house && house.showsServerDown()
                    ? house.kind().trouble() : before;
            health.checkFailed(period, found);
            logger.warn("House model check failed reason={} httpStatus={} elapsedMs={}; next check at {}",
                    found.reason(), e instanceof AiProviderFailure failure ? failure.getHttpStatus() : 0,
                    elapsedMs(started), health.nextCheckAt());
        }
    }

    /**
     * Reads the list again, then asks each model for one token with the check timeout and returns the
     * first that answers. A busy model passes: it works. What the check finds isn't recorded against
     * the models, because one token says little about real work.
     */
    private String answeringModel(AiHouseSettingsRepository.HouseSettings current, String key) {
        Duration timeout = health.schedule().checkTimeout();
        String baseUrl = current.baseUrl();
        roster.listed(baseUrl, server.listModels(baseUrl, key, timeout));
        List<String> models = roster.order(baseUrl);
        if (models.isEmpty()) {
            throw AiHouseFailure.noModels();
        }
        int down = 0;
        int unlisted = 0;
        boolean timedOut = false;
        RuntimeException last = null;
        for (String model : models) {
            try {
                server.probe(baseUrl, key, model, timeout);
                return model;
            } catch (AiHouseFailure e) {
                switch (e.kind()) {
                    case BUSY -> {
                        return model;
                    }
                    case UNREACHABLE, KEY_REFUSED -> throw e;
                    case NOT_LISTED -> {
                        roster.unlisted(model);
                        unlisted++;
                    }
                    default -> {
                        down++;
                        timedOut |= e.kind().trouble() == AiHouseHealth.Trouble.NOT_RESPONDING;
                    }
                }
                last = e;
            } catch (AiProviderFailure e) {
                last = e; // An ordinary failure: try the next model.
            }
        }
        if (down + unlisted == models.size()) {
            throw down > 0 ? AiHouseFailure.everyModel(timedOut ? AiHouseHealth.Trouble.NOT_RESPONDING
                    : AiHouseHealth.Trouble.UNREACHABLE) : AiHouseFailure.noModels();
        }
        throw last;
    }

    /**
     * Lists the models a server offers a key (GET {url}/models), for the admin's Test connection. A
     * blank key uses the saved one. The list real work uses is read from the saved settings instead.
     */
    public ModelList listModels(String baseUrl, String apiKey) {
        if (!AiHouseSettingsRepository.isHttpUrl(baseUrl)) {
            throw new AiProviderFailure(false, "The server URL must start with http:// or https://.");
        }
        String key = apiKey == null || apiKey.isBlank() ? settings.apiKey() : apiKey.trim();
        long started = System.nanoTime();
        List<String> models = server.listModels(AiHouseHttp.trimSlash(baseUrl), key, LIST_TIMEOUT);
        return new ModelList(models, elapsedMs(started));
    }

    private String chat(AiHouseSettingsRepository.HouseSettings current, String key, String model, AiPrompt prompt,
            boolean jsonMode, Instant deadline) {
        Duration timeout = within(Duration.ofSeconds(current.timeoutSeconds()), deadline);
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
            response = server.send(current.baseUrl() + "/chat/completions", key, body, timeout);
        } catch (AiProviderFailure.RejectedRequest e) {
            if (jsonMode && (e.getHttpStatus() == 400 || e.isOperational())) {
                // Some servers or models don't support response_format; the prompt already asks for JSON.
                return chat(current, key, model, prompt, false, deadline);
            }
            throw new AiProviderFailure(true, "The house model could not handle the request.", e.getHttpStatus());
        }
        return AiAnswer.chatText(response);
    }

    /** The timeout, cut to what is left of a waiting user's time limit. */
    private Duration within(Duration timeout, Instant deadline) {
        if (deadline == null) {
            return timeout;
        }
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isZero() || remaining.isNegative()) {
            throw AiHouseFailure.outOfTime();
        }
        return remaining.compareTo(timeout) < 0 ? remaining : timeout;
    }

    /** Takes the server out of service, unless this request's period has already passed. */
    private void takeOut(long period, AiHouseHealth.Trouble trouble, String why) {
        health.failed(period, trouble);
        logger.warn("House model server {} ({}); out of service until a check at {}", trouble.reason(), why,
                health.nextCheckAt());
    }

    private static long elapsedMs(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }
}
