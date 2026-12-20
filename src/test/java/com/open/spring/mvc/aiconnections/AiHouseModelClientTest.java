package com.open.spring.mvc.aiconnections;

import static com.open.spring.mvc.aiconnections.FakeHouseServer.chat;
import static com.open.spring.mvc.aiconnections.FakeHouseServer.fails;
import static com.open.spring.mvc.aiconnections.FakeHouseServer.lists;
import static com.open.spring.mvc.aiconnections.FakeHouseServer.ok;
import static com.open.spring.mvc.aiconnections.FakeHouseServer.published;
import static com.open.spring.mvc.aiconnections.FakeHouseServer.status;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.aiconnections.AiHouseFailure.Kind;
import com.open.spring.mvc.aiconnections.AiHouseHealth.Trouble;
import com.open.spring.mvc.aiconnections.AiHouseModelClient.Reply;

/** Which listed models the house client asks, in what order, and when it counts the server as down. */
class AiHouseModelClientTest {
    private static final String URL = "http://gpu.test/v1";
    private static final String SCORED = chat("{\"score\":1}");
    private static final String NOT_OFFERED = "{\"error\":{\"message\":\"Invalid model name passed in model=qwen3.8:27b\"}}";
    private final FakeHouseServer server = new FakeHouseServer();
    private final AiHouseSettingsRepository settings = mock(AiHouseSettingsRepository.class);
    private AiHouseModelClient house;

    @BeforeEach void setup() {
        when(settings.current()).thenReturn(new AiHouseSettingsRepository.HouseSettings(true, "22:00", "06:00", "UTC",
                AiHouseSettingsRepository.Preset.CUSTOM, URL, 600, false, Map.of(), null, null));
        when(settings.apiKey()).thenReturn("");
        house = client(Runnable::run);
    }

    private AiHouseModelClient client(Executor checks) {
        var client = new AiHouseModelClient(settings, new ObjectMapper(), server.http, AiHouseHealth.Schedule.DEFAULT,
                Duration.ofMinutes(10), checks);
        client.setClock(server.clock);
        return client;
    }

    private List<String> order() {
        return house.roster().models().stream().map(AiHouseModelRoster.ModelRecord::model).toList();
    }

    private static Duration timeout(HttpRequest request) {
        return request.timeout().orElseThrow();
    }

    private static String scoredModel(Reply reply) {
        if (!reply.text().contains("score")) {
            throw new AiProviderFailure.InvalidAnswer("Missing score");
        }
        return reply.model();
    }

    @Test void asksTheFirstListedModelInJsonModeAndStripsThinking() {
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", ok(chat("<think>maybe {\"score\": 0}</think>\n{\"score\": 0.9}")));
        assertEquals(new Reply("qwen", "{\"score\": 0.9}"), house.generate("grade this"));
        assertEquals(List.of("list", "chat:qwen"), server.routes());
        var request = server.last("chat:qwen");
        assertEquals(URL + "/chat/completions", request.uri().toString());
        assertEquals(Duration.ofSeconds(600), timeout(request));
        assertTrue(request.headers().firstValue("Authorization").isEmpty());
        assertTrue(published(request).contains("\"response_format\":{\"type\":\"json_object\"}"));
        assertTrue(published(request).contains("\"stream\":false"));
    }

    @Test void plainTextRequestsDoNotAskForJson() {
        server.on("list", ok(lists("qwen")));
        server.on("chat:qwen", ok(chat("Score 0.9 - Strong")));
        assertEquals("Score 0.9 - Strong", house.generate(AiPrompt.rubric("write a rubric"), false, Reply::text));
        assertFalse(published(server.last("chat:qwen")).contains("response_format"));
    }

    @Test void unsupportedJsonModeIsRetriedWithoutItOnTheSameModel() {
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", status(400, "{\"error\":{\"message\":\"response_format not supported\"}}"), ok(SCORED));
        assertEquals("qwen", house.generate("prompt").model());
        var chats = server.requests("chat:qwen");
        assertEquals(2, chats.size());
        assertFalse(published(chats.get(1)).contains("response_format"));
    }

    @Test void aSafetyRefusalIsNotSentToAnotherModel() {
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", ok("{\"choices\":[{\"finish_reason\":\"content_filter\"}]}"));
        assertFalse(assertThrows(AiProviderFailure.class, () -> house.generate("prompt")).isOperational());
        assertEquals(List.of("list", "chat:qwen"), server.routes());
    }

    @ParameterizedTest @ValueSource(ints = {402, 500})
    void anOrdinaryFailureMovesOnToTheNextModel(int code) {
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", status(code, "{\"error\":{\"message\":\"failed\"}}"));
        server.on("chat:bonsai", ok(SCORED));
        assertEquals("bonsai", house.generate("prompt").model());
        assertEquals(List.of("list", "chat:qwen", "chat:bonsai"), server.routes());
        assertTrue(house.isAvailable());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            400 | {"error":{"message":"Invalid model name passed in model=qwen3.8:27b"}}
            404 | {"error":{"message":"model qwen3.8:27b not found"}}
            403 | {"error":{"message":"key not allowed to access model. This key can only access qwen"}}
            """)
    void aModelTheServerDoesNotOfferCostsOneRequestUntilTheListIsReadAgain(int code, String body) {
        server.on("list", ok(lists("qwen3.8:27b", "qwen")));
        server.on("chat:qwen3.8:27b", status(code, body));
        server.on("chat:qwen", ok(SCORED));
        assertEquals("qwen", house.generate("prompt").model());
        assertEquals("qwen", house.generate("prompt").model());
        // No JSON-mode retry, and left out of the next request.
        assertEquals(List.of("list", "chat:qwen3.8:27b", "chat:qwen", "chat:qwen"), server.routes());
        assertEquals(List.of("qwen"), order());

        server.clock.advance(Duration.ofMinutes(10));
        house.generate("prompt");
        // Listed again, so asked again: only the server's operator can stop listing it.
        assertEquals(List.of("list", "chat:qwen3.8:27b", "chat:qwen"), server.routes().subList(4, 7));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            502 | <html>Bad Gateway</html>
            503 | Service Unavailable
            429 | {"error":{"message":"No deployments available for selected model"}}
            500 | {"error":{"message":"litellm.APIConnectionError: OllamaException - Cannot connect to host"}}
            """)
    void oneUnavailableModelMovesOnButEveryModelUnavailableTakesTheServerOut(int code, String body) {
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", status(code, body));
        server.on("chat:bonsai", ok(SCORED));
        assertEquals("bonsai", house.generate("prompt").model());
        assertTrue(house.isAvailable());
        assertEquals(List.of("bonsai", "qwen"), order());

        server.on("chat:bonsai", status(code, body));
        assertTrue(assertThrows(AiHouseFailure.class, () -> house.generate("prompt")).isOperational());
        assertEquals(Trouble.UNREACHABLE, house.trouble());
        assertEquals(List.of("list", "chat:qwen", "chat:bonsai", "chat:bonsai", "chat:qwen"), server.routes());
    }

    @ParameterizedTest @ValueSource(ints = {408, 504})
    void aGatewayTimeoutOnEveryModelShowsTheServerNotResponding(int code) {
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", status(code, "Gateway Time-out"));
        server.on("probe:bonsai", status(code, "Gateway Time-out"));
        assertThrows(AiHouseFailure.class, () -> house.generate("prompt"));
        assertEquals(Trouble.NOT_RESPONDING, house.trouble());
        assertEquals(server.clock.instant().plus(Duration.ofMinutes(60)), house.downUntil());
        // The second model got a short check, not the work.
        assertEquals(List.of("list", "chat:qwen", "probe:bonsai"), server.routes());
    }

    @Test void everyModelBusyLeavesTheServerInService() {
        String busy = "{\"error\":{\"message\":\"Max parallel request limit reached\"}}";
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", status(429, busy));
        server.on("chat:bonsai", status(429, busy));
        assertEquals(Kind.BUSY, assertThrows(AiHouseFailure.class, () -> house.generate("prompt")).kind());
        assertEquals(List.of("list", "chat:qwen", "chat:bonsai"), server.routes());
        assertTrue(house.isAvailable());
        assertEquals(List.of("qwen", "bonsai"), order());
    }

    @Test void aRefusedConnectionTakesTheServerOutAtOnce() {
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", fails(new ConnectException("refused")));
        assertEquals(Kind.UNREACHABLE, assertThrows(AiHouseFailure.class, () -> house.generate("prompt")).kind());
        assertEquals(Trouble.UNREACHABLE, house.trouble());
        assertThrows(AiProviderFailure.class, () -> house.generate("prompt"));
        assertEquals(List.of("list", "chat:qwen"), server.routes()); // Every model sits behind the same server.
    }

    @Test void aRefusedKeyFailsAtOnceAndLeavesTheServerInService() {
        String refused = "{\"error\":{\"message\":\"Authentication Error, Invalid proxy server token passed\"}}";
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", status(401, refused));
        assertEquals(Kind.KEY_REFUSED, assertThrows(AiHouseFailure.class, () -> house.generate("prompt")).kind());
        assertEquals(List.of("list", "chat:qwen"), server.routes()); // Every model shares the key.

        server.clock.advance(Duration.ofMinutes(10));
        server.on("list", status(401, refused));
        assertEquals(Kind.KEY_REFUSED, assertThrows(AiHouseFailure.class, () -> house.generate("prompt")).kind());
        assertEquals(List.of("list", "chat:qwen", "list"), server.routes()); // The known list isn't used.
        assertTrue(house.isAvailable());
    }

    @Test void aModelWithUnusableAnswersIsTriedLastUntilItsWaitEnds() {
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", ok(chat("{\"unrelated\":true}")));
        server.on("chat:bonsai", ok(SCORED));
        Function<Reply, String> scored = AiHouseModelClientTest::scoredModel;
        assertEquals("bonsai", house.generate(AiPrompt.json("grade"), false, scored));
        assertEquals("bonsai", house.generate(AiPrompt.json("grade"), false, scored));
        assertEquals(List.of("list", "chat:qwen", "chat:bonsai", "chat:bonsai"), server.routes());

        server.clock.advance(Duration.ofMinutes(10));
        assertEquals(List.of("qwen", "bonsai"), order());
        server.on("chat:qwen", ok(SCORED));
        assertEquals("qwen", house.generate(AiPrompt.json("grade"), false, scored));
        var qwen = house.roster().models().getFirst();
        assertEquals(0, qwen.strikes());
        assertEquals("answered", qwen.lastOutcome());
    }

    @Test void afterABackgroundTimeoutEachRemainingModelMustPassAShortCheckFirst() {
        server.on("list", ok(lists("qwen", "bonsai", "inkling")));
        server.on("chat:qwen", fails(new HttpTimeoutException("slow")));
        server.on("probe:bonsai", fails(new HttpTimeoutException("slow")));
        server.on("probe:inkling", ok(chat("O")));
        server.on("chat:inkling", ok(SCORED));
        assertEquals("inkling", house.generate("prompt").model());
        assertEquals(List.of("list", "chat:qwen", "probe:bonsai", "probe:inkling", "chat:inkling"), server.routes());
        var probe = server.last("probe:bonsai");
        assertEquals(Duration.ofSeconds(60), timeout(probe));
        assertTrue(published(probe).contains("\"max_tokens\":1"));
        assertTrue(house.isAvailable());
        assertEquals(List.of("inkling", "qwen", "bonsai"), order());
    }

    @Test void aCheckRequestTheServerRejectsStillLetsTheModelTryTheWork() {
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", fails(new HttpTimeoutException("slow")));
        server.on("probe:bonsai", status(400, "{\"error\":{\"message\":\"max_tokens is not supported\"}}"));
        server.on("chat:bonsai", ok(SCORED));
        assertEquals("bonsai", house.generate("prompt").model());
        assertEquals(List.of("list", "chat:qwen", "probe:bonsai", "chat:bonsai"), server.routes());
    }

    @Test void aWaitingUsersTimeLimitIsSharedByEveryModelAndNeverTakesTheServerOut() {
        AiPrompt grade = AiPrompt.grading("prompt", 0); // 15 seconds.
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", fails(new HttpTimeoutException("slow")).taking(Duration.ofSeconds(10)));
        server.on("chat:bonsai", ok(SCORED));
        assertEquals("bonsai", house.generate(grade, true, Reply::model));
        assertEquals(Duration.ofSeconds(10), timeout(server.last("list")));
        assertEquals(Duration.ofSeconds(15), timeout(server.last("chat:qwen")));
        assertEquals(Duration.ofSeconds(5), timeout(server.last("chat:bonsai")));

        server.on("chat:qwen", fails(new HttpTimeoutException("slow")).taking(Duration.ofSeconds(15)));
        assertThrows(AiHouseFailure.class, () -> house.generate(grade, true, Reply::model));
        // No time was left for bonsai, and too slow for a waiting user isn't down.
        assertEquals(List.of("list", "chat:qwen", "chat:bonsai", "chat:qwen"), server.routes());
        assertTrue(house.isAvailable());
        assertEquals(List.of("qwen", "bonsai"), order());
    }

    @Test void aServerThatOffersNoModelsIsOutOfService() {
        server.on("list", ok(lists()));
        assertEquals(Kind.NO_MODELS, assertThrows(AiHouseFailure.class, () -> house.generate("prompt")).kind());
        assertEquals(Trouble.NO_MODELS, house.trouble());
        assertEquals(server.clock.instant().plus(Duration.ofMinutes(10)), house.downUntil());

        house.resetBreaker();
        server.on("list", ok(lists("qwen3.8:27b")));
        server.on("chat:qwen3.8:27b", status(400, NOT_OFFERED));
        assertEquals(Kind.NO_MODELS, assertThrows(AiHouseFailure.class, () -> house.generate("prompt")).kind());
        assertEquals(Trouble.NO_MODELS, house.trouble());
    }

    @Test void aListThatCannotBeReadAgainKeepsTheKnownOneUntilTheNextRefresh() {
        server.on("list", ok(lists("qwen")));
        server.on("chat:qwen", ok(SCORED));
        house.generate("prompt");
        server.clock.advance(Duration.ofMinutes(10));
        server.on("list", status(500, "{\"error\":{\"message\":\"internal\"}}"));
        house.generate("prompt");
        house.generate("prompt");
        assertEquals(List.of("list", "chat:qwen", "list", "chat:qwen", "chat:qwen"), server.routes());
    }

    @Test void withNoListKnownARejectedListReadStillLetsTheRouterMoveOn() {
        server.on("list", status(400, "{\"error\":{\"message\":\"bad request\"}}"));
        var failure = assertThrows(AiProviderFailure.class, () -> house.generate("prompt"));
        assertTrue(failure.isOperational());
        assertEquals(400, failure.getHttpStatus());
        assertTrue(house.isAvailable());
    }

    @Test void anOutOfServiceServerReturnsOnlyWhenADueCheckFindsAModelAnswering() {
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", fails(new ConnectException("refused")));
        assertThrows(AiHouseFailure.class, () -> house.generate("prompt"));
        assertEquals(server.clock.instant().plus(Duration.ofMinutes(10)), house.downUntil());
        house.checkIfDue();
        assertEquals(2, server.routes().size()); // Not due yet.

        server.clock.set(house.downUntil());
        server.on("list", fails(new ConnectException("refused")));
        house.checkIfDue();
        assertFalse(house.isAvailable());
        assertEquals(server.clock.instant().plus(Duration.ofMinutes(20)), house.downUntil());

        server.clock.set(house.downUntil());
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("probe:qwen", fails(new HttpTimeoutException("slow")));
        server.on("probe:bonsai", ok(chat("O")));
        house.checkIfDue();
        assertTrue(house.isAvailable());
        assertEquals(2, house.health().strikes());
        assertEquals(List.of("list", "chat:qwen", "list", "list", "probe:qwen", "probe:bonsai"), server.routes());
        assertEquals(Duration.ofSeconds(60), timeout(server.last("probe:qwen")));

        // Answers the caller can't use aren't real work done, so the strikes stay until one can be used.
        server.on("chat:qwen", ok(chat("{}")));
        server.on("chat:bonsai", ok(chat("{}")));
        assertThrows(AiProviderFailure.InvalidAnswer.class,
                () -> house.generate(AiPrompt.json("grade"), false, AiHouseModelClientTest::scoredModel));
        assertEquals(2, house.health().strikes());
        house.generate("prompt");
        assertEquals(0, house.health().strikes());
    }

    @Test void aBusyModelPassesTheCheck() {
        server.on("list", fails(new ConnectException("refused")));
        assertThrows(AiHouseFailure.class, () -> house.generate("prompt"));
        server.clock.set(house.downUntil());
        server.on("list", ok(lists("qwen")));
        server.on("probe:qwen", status(429, "{\"error\":{\"message\":\"Max parallel request limit reached\"}}"));
        house.checkIfDue();
        assertTrue(house.isAvailable());
    }

    @Test void aCheckStillRunningIsNotStartedAgain() {
        List<Runnable> held = new ArrayList<>();
        house = client(held::add);
        server.on("list", fails(new ConnectException("refused")));
        assertThrows(AiHouseFailure.class, () -> house.generate("prompt"));
        server.clock.set(house.downUntil());
        house.checkIfDue();
        house.checkIfDue();
        assertEquals(1, held.size());
        held.getFirst().run();
        assertEquals(server.clock.instant().plus(Duration.ofMinutes(20)), house.downUntil()); // One strike, not two.
        server.clock.set(house.downUntil());
        house.checkIfDue();
        assertEquals(2, held.size());
    }

    @Test void anAdminResetReturnsTheServerAndReadsTheListAgainButKeepsWhatWasLearned() {
        server.on("list", ok(lists("qwen", "bonsai")));
        server.on("chat:qwen", status(500, "{\"error\":{\"message\":\"failed\"}}"));
        server.on("chat:bonsai", fails(new ConnectException("refused")));
        assertThrows(AiHouseFailure.class, () -> house.generate("prompt"));
        assertFalse(house.isAvailable());

        house.resetBreaker();
        assertTrue(house.isAvailable());
        assertEquals(0, house.health().strikes());
        server.on("chat:bonsai", ok(SCORED));
        assertEquals("bonsai", house.generate("prompt").model()); // qwen failed, so it is still tried last.
        assertEquals(List.of("list", "chat:qwen", "chat:bonsai", "list", "chat:bonsai"), server.routes());
    }

    @Test void listModelsReadsTheOpenAiAndOllamaShapesForTheAdminTest() {
        server.on("list", ok("{\"data\":[{\"id\":\"qwen\"},{\"id\":\"bonsai\"},{\"id\":\"qwen\"}]}"),
                ok("{\"models\":[{\"name\":\"llama\"},{\"model\":\"gemma\"}]}"));
        assertEquals(List.of("qwen", "bonsai"), house.listModels(URL + "/", "k").models());
        assertEquals(List.of("llama", "gemma"), house.listModels(URL, null).models());
        var requests = server.requests("list");
        assertEquals(URL + "/models", requests.get(0).uri().toString());
        assertEquals("Bearer k", requests.get(0).headers().firstValue("Authorization").orElseThrow());
        assertTrue(requests.get(1).headers().firstValue("Authorization").isEmpty()); // No key is saved.
        assertThrows(AiProviderFailure.class, () -> house.listModels("file:///etc/passwd", null));
        assertEquals(2, server.routes().size());
    }
}
