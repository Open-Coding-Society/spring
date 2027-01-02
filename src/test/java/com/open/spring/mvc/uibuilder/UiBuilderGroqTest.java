package com.open.spring.mvc.uibuilder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.support.ExecutorServiceAdapter;
import org.springframework.core.task.SyncTaskExecutor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.aiconnections.AiConnectionService;
import com.open.spring.mvc.aiconnections.AiGradingRouter;
import com.open.spring.mvc.aiconnections.AiHouseModelClient;
import com.open.spring.mvc.aiconnections.AiProviderClient;
import com.open.spring.mvc.aiconnections.AiProviderFailure;
import com.open.spring.mvc.aiconnections.FakeGroqServer;
import com.open.spring.mvc.aiconnections.GroqPageShare;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Answer;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Reason;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.State;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Writers;
import com.open.spring.mvc.uibuilder.UiBuilderPageService.Caller;

/** Build with AI while the house is out and the school has a Groq key. Groq is a stand-in on localhost. */
class UiBuilderGroqTest {
    private final UiBuilderTestStore store = new UiBuilderTestStore();
    private final AiConnectionService connections = mock(AiConnectionService.class);
    private final AiHouseModelClient house = mock(AiHouseModelClient.class);
    private final Caller hop = new Caller(1, "hop", "Hop Student", false);
    private FakeGroqServer groq;
    private AiGradingRouter router;
    private UiBuilderAiService ai;

    @BeforeEach
    void setUp() throws Exception {
        store.person(1, "hop", "Hop Student");
        groq = new FakeGroqServer(Clock.systemUTC());
        when(connections.credential(anyLong(), any())).thenReturn(Optional.empty());
        router = new AiGradingRouter(connections,
                new AiProviderClient(new ObjectMapper(), "http://127.0.0.1:1/gemini", "openai/gpt-oss-20b", groq.url()),
                house, new GroqPageShare(true, 60_000, 20), "school-gemini", "school-groq");
        start();
    }

    private void start() {
        ExecutorServiceAdapter atOnce = new ExecutorServiceAdapter(new SyncTaskExecutor());
        ai = new UiBuilderAiService(router, store.people, Clock.systemUTC(), atOnce, atOnce);
    }

    @AfterEach
    void tearDown() {
        groq.close();
    }

    private Answer ask(String kind, String text, boolean groqToo) {
        String id = ai.start(hop, kind, "Answer with JSON.", text, groqToo).answer().id();
        return ai.find(hop, id).orElseThrow();
    }

    @Test
    void saysGroqWritesItOnlyWhileTheHouseIsOut() {
        assertEquals(new Writers(false, false, GroqPageShare.State.READY), ai.writers(hop));
        when(house.isAvailable()).thenReturn(true);
        assertEquals(new Writers(false, true, null), ai.writers(hop));
    }

    /** What somebody typed goes to Groq only when their page told them it would. */
    @Test
    void groqWritesOnlyForAPageThatSaidSo() {
        assertEquals(Reason.UNAVAILABLE, ask("page", "A page for our flood app", false).reason());
        assertEquals(List.of(), groq.asked);
        Answer page = ask("page", "A page for our flood app", true);
        assertEquals(State.READY, page.state());
        assertEquals(groq.answer, page.answer());
    }

    @Test
    void aPageMayRunLongAndItsCheckMayNot() {
        ask("page", "A page for our flood app", true);
        groq.answer = "{\"made_up\":[3]}";
        assertEquals(groq.answer, ask("check", "1. We won.", true).answer());
        assertEquals(List.of(2_800, 1_000), groq.asked.stream().map(body -> body.path("max_completion_tokens").asInt()).toList());
    }

    @Test
    void saysWhenThereIsMoreThanGroqTakesAtOnce() {
        assertEquals(Reason.TOO_LONG, ask("page", "x".repeat(30_000), true).reason());
        groq.next(413, "{\"error\":{\"message\":\"Request too large\"}}");
        assertEquals(Reason.TOO_LONG, ask("page", "A page for our flood app", true).reason());
    }

    @Test
    void whenGroqHasNoRoomTheAiIsOffAndTheEditorCanSayWhy() {
        groq.next(429, "{\"error\":{\"message\":\"Rate limit reached\"}}");
        assertEquals(Reason.UNAVAILABLE, ask("page", "A page for our flood app", true).reason());
        assertEquals(new Writers(false, false, GroqPageShare.State.BUSY), ai.writers(hop));
    }

    @Test
    void whenSomebodyIsWaitingForGroqTheReasonIsThatItIsBusy() {
        AiGradingRouter busy = mock(AiGradingRouter.class);
        when(busy.generate(any(), any(), any(), any())).thenThrow(new AiProviderFailure.Busy("waiting"));
        router = busy;
        start();
        assertEquals(Reason.BUSY, ask("page", "A page for our flood app", true).reason());
    }

    @Test
    void anAnswerThatIsNotAPageIsUnreadable() {
        groq.answer = "Here you go!";
        assertEquals(Reason.UNREADABLE, ask("page", "A page for our flood app", true).reason());
        int asked = groq.asked.size();
        assertNull(ask("check", "1. We won.", false).answer());
        assertEquals(asked, groq.asked.size());
    }
}
