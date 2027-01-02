package com.open.spring.mvc.uibuilder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import com.open.spring.mvc.aiconnections.AiGradingRouter;
import com.open.spring.mvc.aiconnections.AiHouseModelClient;
import com.open.spring.mvc.aiconnections.AiPrompt;
import com.open.spring.mvc.aiconnections.AiProvider;
import com.open.spring.mvc.aiconnections.AiProviderFailure;
import com.open.spring.mvc.aiconnections.AiTestProvider;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Answer;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Reason;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Refusal;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Started;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.State;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Writers;
import com.open.spring.mvc.uibuilder.UiBuilderPageService.Caller;

class UiBuilderAiServiceTest {
    private static final String PAGE = "{\"title\":\"Flood Watch\",\"sections\":[]}";

    private final AiTestProvider provider = new AiTestProvider();
    private final UiBuilderTestStore store = new UiBuilderTestStore();
    private final ByHand writers = new ByHand();
    private final ByHand houseWriters = new ByHand();
    private final AiHouseModelClient house = mock(AiHouseModelClient.class);
    private final AiGradingRouter router = new AiGradingRouter(provider.connections, provider.client, house,
            "school-gemini", "school-groq");
    private final Caller hop = new Caller(1, "hop", "Hop Student", false);
    private final Caller ada = new Caller(2, "ada", "Ada Student", false);
    private Instant now = Instant.parse("2027-01-11T17:00:00Z");
    private UiBuilderAiService ai;

    @BeforeEach
    void setUp() {
        store.person(1, "hop", "Hop Student");
        store.person(2, "ada", "Ada Student");
        when(provider.connections.credential(anyLong(), eq(AiProvider.gemini))).thenReturn(Optional.of("own-key"));
        ai = new UiBuilderAiService(router, store.people, new Clock() {
            @Override public Instant instant() { return now; }
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        }, writers, houseWriters);
        provider.reply(PAGE);
    }

    private Answer start(Caller who) {
        Started started = ai.start(who, "page", "Answer with JSON.", "A page for our flood app", false);
        assertNull(started.refusal());
        return started.answer();
    }

    private Answer finished(Caller who) {
        String id = start(who).id();
        writers.runAll();
        return ai.find(who, id).orElseThrow();
    }

    @Test
    void anAnswerIsWritingUntilTheAiIsDone() {
        Answer started = start(hop);
        assertEquals(State.WRITING, started.state());
        assertNull(started.answer());
        assertEquals(State.WRITING, ai.find(hop, started.id()).orElseThrow().state());
        writers.runAll();
        Answer ready = ai.find(hop, started.id()).orElseThrow();
        assertEquals(State.READY, ready.state());
        assertEquals(PAGE, ready.answer());
    }

    @Test
    void theSchoolsRulesComeBeforeThePagesInstructions() {
        finished(hop);
        AiPrompt prompt = provider.prompt();
        assertTrue(prompt.instruction().startsWith(UiBuilderAiService.SCHOOL_RULES));
        assertTrue(prompt.instruction().endsWith("Answer with JSON."));
        assertEquals("A page for our flood app", prompt.text());
        assertEquals(AiPrompt.Kind.JSON, prompt.kind());
        assertEquals(Duration.ofSeconds(60), prompt.timeout());
        verify(provider.client).generate(eq(AiProvider.gemini), eq("own-key"), any());
    }

    @Test
    void withoutTheirOwnKeyTheHouseWritesAndNeverTheSchoolsKeys() {
        when(provider.client.isConfigured(any())).thenReturn(true);
        when(provider.connections.credential(anyLong(), any())).thenReturn(Optional.empty());
        assertEquals(new Writers(false, false, null), ai.writers(hop));
        String id = start(hop).id();
        assertTrue(writers.waiting.isEmpty()); // it waits in the house's line, not with the fast ones
        houseWriters.runAll();
        assertEquals(Reason.UNAVAILABLE, ai.find(hop, id).orElseThrow().reason());

        when(house.isAvailable()).thenReturn(true);
        when(house.generate(any(), eq(true), any())).thenReturn(PAGE);
        assertEquals(new Writers(false, true, null), ai.writers(hop));
        id = start(hop).id();
        houseWriters.runAll();
        assertEquals(PAGE, ai.find(hop, id).orElseThrow().answer());
        verify(provider.client, never()).generate(any(), any(), any());
    }

    @Test
    void theHouseAnswersWhenTheirOwnKeyCannot() {
        provider.fail(new AiProviderFailure(true, "quota", 429));
        when(house.isAvailable()).thenReturn(true);
        when(house.generate(any(), eq(true), any())).thenReturn(PAGE);
        assertEquals(new Writers(true, true, null), ai.writers(hop));
        assertEquals(PAGE, finished(hop).answer());
        verify(provider.client, never()).generate(any(), eq("school-gemini"), any());
    }

    /** Without a requester the router would use the school's keys. */
    @Test
    void anAccountDeletedMeanwhileGetsNoAnswer() {
        String id = start(hop).id();
        when(store.people.findById(1L)).thenReturn(Optional.empty());
        writers.runAll();
        assertEquals(Reason.UNAVAILABLE, ai.find(hop, id).orElseThrow().reason());
        verify(provider.client, never()).generate(any(), any(), any());
    }

    @Test
    void anAnswerBelongsToWhoeverAskedForIt() {
        String id = start(hop).id();
        assertTrue(ai.find(ada, id).isEmpty());
        assertFalse(ai.cancel(ada, id));
        assertTrue(ai.find(hop, id).isPresent());
        assertTrue(ai.find(hop, "not-an-id").isEmpty());
    }

    @Test
    void anAnswerWithoutAPageIsUnreadableButASlipInTheJsonIsLeftToTheEditor() {
        provider.reply("Sure! Here is your page.");
        assertEquals(Reason.UNREADABLE, finished(hop).reason());
        String slip = "```json\n{\"title\":\"Flood Watch\",\"sections\":[{\"columns\":[[]}]}\n```";
        provider.reply(slip);
        assertEquals(slip, finished(hop).answer());
    }

    @Test
    void aCheckNeedsItsOwnKey() {
        provider.reply("{\"made_up\":[3]}");
        String id = ai.start(hop, "check", "List the numbers.", "1. We won.", false).answer().id();
        writers.runAll();
        assertEquals("{\"made_up\":[3]}", ai.find(hop, id).orElseThrow().answer());
        provider.reply(PAGE);
        id = ai.start(hop, "check", "List the numbers.", "1. We won.", false).answer().id();
        writers.runAll();
        assertEquals(Reason.UNREADABLE, ai.find(hop, id).orElseThrow().reason());
    }

    @Test
    void failuresSayWhetherTryingAgainCanHelp() {
        provider.fail(new AiProviderFailure(true, "quota"));
        assertEquals(Reason.UNAVAILABLE, finished(hop).reason());
        provider.fail(new AiProviderFailure(false, "declined"));
        assertEquals(Reason.DECLINED, finished(hop).reason());
        provider.fail(new IllegalStateException("a bug"));
        assertEquals(Reason.UNAVAILABLE, finished(hop).reason());
        provider.reply("```json\n{\"declined\": \"That is cruel to a real person.\"}\n```"); // what SCHOOL_RULES asks for
        assertEquals(Reason.DECLINED, finished(hop).reason());
    }

    @Test
    void onePageAtATimeForEachPerson() {
        start(hop);
        assertEquals(Refusal.STILL_WRITING, ai.start(hop, "page", "i", "t", false).refusal());
        assertNull(ai.start(ada, "page", "i", "t", false).refusal());
        writers.runAll();
        assertNull(ai.start(hop, "page", "i", "t", false).refusal());
    }

    @Test
    void anOldAnswerGoesByItselfAndOneStillBeingWrittenIsStopped() {
        String ready = finished(hop).id();
        String writing = start(ada).id();
        now = now.plus(UiBuilderAiService.KEPT).minusSeconds(1);
        ai.forgetOld();
        assertTrue(ai.find(hop, ready).isPresent());
        now = now.plusSeconds(1);
        ai.forgetOld();
        assertTrue(ai.find(hop, ready).isEmpty());
        assertTrue(ai.find(ada, writing).isEmpty());
        writers.runAll();
        verify(provider.client, times(1)).generate(any(), any(), any()); // only hop's: ada's never ran
    }

    @Test
    void aCancelledRequestGivesItsPlaceInTheQueueToTheNext() throws Exception {
        CountDownLatch busy = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        ThreadPoolExecutor one = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1));
        try {
            one.submit(() -> { busy.countDown(); done.await(); return null; });
            assertTrue(busy.await(5, TimeUnit.SECONDS));
            UiBuilderAiService small = new UiBuilderAiService(router, store.people, Clock.systemUTC(), one, houseWriters);
            String waiting = small.start(hop, "page", "Answer with JSON.", "A page", false).answer().id();
            assertEquals(Refusal.BUSY, small.start(ada, "page", "Answer with JSON.", "A page", false).refusal());
            assertTrue(small.cancel(hop, waiting));
            assertNull(small.start(ada, "page", "Answer with JSON.", "A page", false).refusal());
        } finally {
            done.countDown();
            one.shutdownNow();
        }
    }

    @Test
    void cancellingFreesThePersonAndForgetsTheAnswer() {
        String id = start(hop).id();
        assertTrue(ai.cancel(hop, id));
        assertTrue(ai.find(hop, id).isEmpty());
        writers.runAll();
        verify(provider.client, never()).generate(any(), any(), any());
        assertNull(ai.start(hop, "page", "i", "t", false).refusal());
    }

    @Test
    void theHourlyLimitIsPerPersonAndPassesWithTheHour() {
        for (int i = 0; i < UiBuilderAiService.PER_HOUR; i++) {
            assertEquals(State.READY, finished(hop).state());
        }
        assertEquals(Refusal.HOURLY_LIMIT, ai.start(hop, "page", "i", "t", false).refusal());
        assertEquals(State.READY, finished(ada).state());
        now = now.plus(Duration.ofMinutes(61));
        assertEquals(State.READY, finished(hop).state());
    }

    @Test
    void anAnswerIsForgottenInTime() {
        String id = finished(hop).id();
        now = now.plus(UiBuilderAiService.KEPT).plusSeconds(1);
        start(ada);
        assertTrue(ai.find(hop, id).isEmpty());
    }

    @Test
    void refusesWhatIsMissingUnknownOrTooLong() {
        assertEquals(Refusal.INVALID, ai.start(hop, "poem", "i", "t", false).refusal());
        assertEquals(Refusal.INVALID, ai.start(hop, null, "i", "t", false).refusal());
        assertEquals(Refusal.INVALID, ai.start(hop, "page", " ", "t", false).refusal());
        assertEquals(Refusal.INVALID, ai.start(hop, "page", "i", null, false).refusal());
        assertEquals(Refusal.INVALID, ai.start(hop, "page", "i".repeat(UiBuilderAiService.MAX_INSTRUCTIONS + 1), "t", false).refusal());
        assertEquals(Refusal.INVALID, ai.start(hop, "page", "i", "t".repeat(UiBuilderAiService.MAX_TEXT + 1), false).refusal());
        assertTrue(writers.waiting.isEmpty());
    }

    @Test
    void aFullQueueIsBusyAndCostsNothing() {
        writers.full = true;
        assertEquals(Refusal.BUSY, ai.start(hop, "page", "i", "t", false).refusal());
        writers.full = false;
        assertNull(ai.start(hop, "page", "i", "t", false).refusal());
    }

    @Test
    void logLinesNameThePageRequestAndTheThreadIsLeftClean() {
        when(provider.client.generate(any(), any(), any())).thenAnswer(call -> {
            assertEquals("ui-builder-page:1", MDC.get("aiSubmissionId"));
            return PAGE;
        });
        assertEquals(State.READY, finished(hop).state());
        assertNull(MDC.get("aiSubmissionId"));
    }

    /** Runs what was submitted when the test says so, on the test's own thread. */
    private static final class ByHand extends AbstractExecutorService {
        private final List<Runnable> waiting = new ArrayList<>();
        private boolean full;

        void runAll() {
            List<Runnable> ready = List.copyOf(waiting);
            waiting.clear();
            ready.forEach(Runnable::run);
        }

        @Override public void execute(Runnable command) {
            if (full) throw new RejectedExecutionException();
            waiting.add(command);
        }
        @Override public void shutdown() { waiting.clear(); }
        @Override public List<Runnable> shutdownNow() { return List.of(); }
        @Override public boolean isShutdown() { return false; }
        @Override public boolean isTerminated() { return false; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
    }
}
