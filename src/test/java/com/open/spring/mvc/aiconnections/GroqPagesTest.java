package com.open.spring.mvc.aiconnections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.aiconnections.AiGradingRouter.Order;
import com.open.spring.mvc.aiconnections.GroqPageShare.State;
import com.open.spring.mvc.person.Person;
import com.sun.net.httpserver.HttpServer;

/**
 * Build with AI while the house is out of service, over real requests: a pretend Groq that keeps its
 * minute of 8,000 tokens, and a pretend Gemini that only counts who calls it.
 */
class GroqPagesTest {
    private final FakeHouseServer.TestClock clock = new FakeHouseServer.TestClock(Instant.parse("2027-01-04T17:00:00Z"));
    private final AiConnectionService connections = mock(AiConnectionService.class);
    private final AiHouseModelClient house = mock(AiHouseModelClient.class);
    private final Person student = mock(Person.class);
    private final AtomicInteger geminiCalls = new AtomicInteger();
    private FakeGroqServer groq;
    private HttpServer gemini;
    private AiProviderClient client;
    private AiGradingRouter router;
    private Runnable meanwhile = () -> {};

    @BeforeEach
    void setUp() throws Exception {
        groq = new FakeGroqServer(clock);
        gemini = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        gemini.createContext("/", exchange -> {
            try (exchange) {
                geminiCalls.incrementAndGet();
                exchange.sendResponseHeaders(503, -1);
            }
        });
        gemini.start();
        client = new AiProviderClient(new ObjectMapper(), "http://127.0.0.1:" + gemini.getAddress().getPort() + "/generate",
                "openai/gpt-oss-20b", groq.url());
        when(student.getId()).thenReturn(7L);
        when(connections.credential(anyLong(), any())).thenReturn(Optional.empty());
        router = router(true, "school-groq");
    }

    @AfterEach
    void tearDown() {
        groq.close();
        gemini.stop(0);
    }

    private AiGradingRouter router(boolean on, String groqKey) {
        return router(on, groqKey, 60_000);
    }

    private AiGradingRouter router(boolean on, String groqKey, int tokensADay) {
        GroqPageShare share = new GroqPageShare(on, tokensADay, 20, clock, wait -> {
            meanwhile.run();
            clock.advance(wait);
        });
        return new AiGradingRouter(connections, client, house, share, "school-gemini", groqKey);
    }

    private static AiPrompt prompt(int letters, int answerTokens, Duration timeout) {
        return new AiPrompt(AiPrompt.Kind.JSON, "x".repeat(letters), 0, "", List.of(), Map.of(), timeout, 0.3,
                Duration.ofMinutes(8), answerTokens);
    }

    private static AiPrompt page() {
        return prompt(12_000, 2_800, Duration.ofSeconds(60));
    }

    private static AiPrompt check() {
        return prompt(3_600, 1_000, Duration.ofSeconds(60));
    }

    private String ask(AiPrompt prompt) {
        return router.generate(prompt, student, Order.PERSONAL_HOUSE_THEN_GROQ, Function.identity());
    }

    @Test
    void groqWritesAPageWhileTheHouseIsOut() {
        assertEquals(State.READY, router.groqForPages());
        assertEquals(groq.answer, ask(page()));
        assertEquals("openai/gpt-oss-20b", groq.asked.getFirst().path("model").asText());
        assertEquals(2_800, groq.asked.getFirst().path("max_completion_tokens").asInt());
        assertEquals("low", groq.asked.getFirst().path("reasoning_effort").asText());
    }

    @Test
    void aWholeDaysPagesNeverGoOverGroqsMinute() {
        int pages = 0;
        while (router.groqForPages() == State.READY) {
            ask(page());
            groq.answerTokens = 300;
            ask(check());
            groq.answerTokens = 1_700;
            pages++;
        }
        assertEquals(9, pages);
        assertTrue(groq.statuses.stream().allMatch(status -> status == 200), groq.statuses.toString());
        assertEquals(State.USED_UP, router.groqForPages());
    }

    /** The school pays for Gemini, and its owner said a page never uses it: whatever else happens, no request goes there. */
    @Test
    void theSchoolsGeminiKeyIsNeverReached() {
        ask(page());
        for (int status : List.of(400, 401, 413, 429, 500, 503)) {
            groq.next(status, "{\"error\":{\"message\":\"no\"}}");
            assertThrows(AiProviderFailure.class, () -> ask(page()), "HTTP " + status);
            clock.advance(GroqPageShare.REST);
        }
        groq.next(200, "{\"choices\":[]}");
        assertThrows(AiProviderFailure.class, () -> ask(page()));
        router = router(true, "school-groq", 1_000);
        assertThrows(AiProviderFailure.class, () -> ask(page())); // used up
        router = router(true, "");
        assertThrows(AiProviderFailure.class, () -> ask(page())); // no Groq key
        router = router(false, "school-groq");
        assertThrows(AiProviderFailure.class, () -> ask(page())); // turned off
        when(house.isAvailable()).thenReturn(true);
        when(house.generate(any(), eq(true), any())).thenThrow(new AiProviderFailure(true, "down", 503));
        assertThrows(AiProviderFailure.class, () -> ask(page())); // the house failed
        assertEquals(0, geminiCalls.get());
    }

    /** Without somebody asking, the router uses every key the school has. */
    @Test
    void aPageNeedsThePersonWhoAskedForIt() {
        assertThrows(IllegalArgumentException.class,
                () -> router.generate(page(), null, Order.PERSONAL_HOUSE_THEN_GROQ, Function.identity()));
        Person unsaved = mock(Person.class);
        when(unsaved.getId()).thenReturn(null);
        assertThrows(IllegalArgumentException.class,
                () -> router.generate(page(), unsaved, Order.PERSONAL_HOUSE_THEN_GROQ, Function.identity()));
        assertEquals(0, geminiCalls.get());
        assertEquals(List.of(), groq.asked);
    }

    @Test
    void theirOwnKeyGoesFirstThenTheHouseThenGroq() {
        when(connections.credential(7L, AiProvider.groq)).thenReturn(Optional.of("own-groq"));
        when(house.isAvailable()).thenReturn(true, false);
        when(house.generate(any(), eq(true), any())).thenThrow(new AiProviderFailure(true, "down", 503));
        groq.next(429, "{\"error\":{\"message\":\"their own limit\"}}");
        assertEquals(groq.answer, ask(page()));
        assertEquals(List.of(429, 200), groq.statuses);
        verify(house).generate(any(), eq(true), any());
    }

    @Test
    void groqStaysOutOfItWhileTheHouseIsInService() {
        when(house.isAvailable()).thenReturn(true);
        assertNull(router.groqForPages());
        when(house.generate(any(), eq(true), any())).thenThrow(new AiProviderFailure.InvalidAnswer("not a page"));
        assertThrows(AiProviderFailure.InvalidAnswer.class, () -> ask(page()));
        assertEquals(List.of(), groq.asked);
    }

    /** Groq counts a request from when it arrives, which is a little after it was sent. */
    @Test
    void aPageThatWaitedDoesNotArriveBeforeTheMinuteIsOver() {
        groq.onTheWay = Duration.ofSeconds(3);
        ask(page());
        groq.onTheWay = Duration.ZERO;
        ask(page());
        assertEquals(List.of(200, 200), groq.statuses);
    }

    @Test
    void aPageThatWaitedForGroqDoesNotGoThereWhenTheHouseIsBack() {
        ask(page());
        meanwhile = () -> when(house.isAvailable()).thenReturn(true);
        assertTrue(assertThrows(AiProviderFailure.class, () -> ask(page())).isOperational());
        assertEquals(1, groq.asked.size());
    }

    @Test
    void whenSomebodyIsWaitingForGroqTheNextPersonHearsThatItIsBusy() {
        ask(page());
        meanwhile = () -> assertThrows(AiProviderFailure.Busy.class, () -> ask(page()));
        ask(page());
        assertEquals(2, groq.asked.size());
    }

    /** Their key has its own limits, and nobody asked for shorter pages from it. */
    @Test
    void aPersonsOwnGroqKeyIsAskedAsItAlwaysWas() {
        when(connections.credential(7L, AiProvider.groq)).thenReturn(Optional.of("own-groq"));
        ask(page());
        assertFalse(groq.asked.getFirst().has("max_completion_tokens"));
        assertFalse(groq.asked.getFirst().has("reasoning_effort"));
    }

    @Test
    void groqIsOnlyOfferedWithAKeyAndTurnedOn() {
        assertNull(router(true, "").groqForPages());
        assertNull(router(true, " ").groqForPages());
        assertNull(router(false, "school-groq").groqForPages());
        client = new AiProviderClient(new ObjectMapper(), "", "", groq.url()); // GROQ_GRADING_MODEL set to nothing
        assertNull(router(true, "school-groq").groqForPages());
    }

    @Test
    void afterA429PagesLeaveGroqToGrading() {
        groq.next(429, "{\"error\":{\"message\":\"Rate limit reached\"}}");
        assertEquals(429, assertThrows(AiProviderFailure.class, () -> ask(page())).getHttpStatus());
        assertEquals(State.BUSY, router.groqForPages());
        assertThrows(AiProviderFailure.class, () -> ask(page()));
        assertEquals(1, groq.asked.size());
    }

    @Test
    void aPageTooLongForGroqsMinuteIsNotSentAndSaysSo() {
        AiProviderFailure failure = assertThrows(AiProviderFailure.class, () -> ask(prompt(30_000, 2_800, Duration.ofSeconds(60))));
        assertEquals(413, failure.getHttpStatus());
        assertEquals(List.of(), groq.asked);
    }

    @Test
    void aSlowAnswerIsGivenUpAndTheNextPageMayStillTry() {
        groq.hangs = true;
        AiProviderFailure failure = assertThrows(AiProviderFailure.class, () -> ask(prompt(12_000, 2_800, Duration.ofMillis(300))));
        assertTrue(failure.isOperational());
        assertEquals(State.READY, router.groqForPages());
    }

    @Test
    void anAnswerThatIsNotAPageIsInvalidSoTheEditorAsksAgain() {
        groq.answer = "Here you go!";
        assertInstanceOf(AiProviderFailure.InvalidAnswer.class, assertThrows(AiProviderFailure.class,
                () -> router.generate(page(), student, Order.PERSONAL_HOUSE_THEN_GROQ, reply -> {
                    throw new AiProviderFailure.InvalidAnswer("not a page");
                })));
    }

    /** Grading keeps its own budget, and a page that may not use Groq never does. */
    @Test
    void everyOtherOrderIsAsItWas() {
        assertThrows(AiProviderFailure.class,
                () -> router.generate(page(), student, Order.PERSONAL_THEN_HOUSE, Function.identity()));
        assertEquals(List.of(), groq.asked);
        router.generate(AiPrompt.grading("x".repeat(400), 2), student, Order.SCHOOL_FIRST, Function.identity());
        assertEquals(704, groq.asked.getFirst().path("max_completion_tokens").asInt());
        assertFalse(groq.asked.getFirst().has("reasoning_effort"));
        verify(house, never()).generate(any(), eq(true), any());
    }
}
