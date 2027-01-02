package com.open.spring.mvc.uibuilder;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.open.spring.mvc.aiconnections.GroqPageShare.State;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Answer;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Reason;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Refusal;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Started;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Writers;

/** The HTTP contract of /api/ui-builder/ai; the rules are in UiBuilderAiServiceTest. */
class UiBuilderAiHttpTest {
    private static final String ORIGIN = "http://localhost:4500";
    private static final String AI = "/api/ui-builder/ai";
    private static final String PATH = AI + "/answers";
    private static final String BODY = "{\"kind\":\"page\",\"instructions\":\"i\",\"text\":\"t\"}";

    private final UiBuilderAiService ai = mock(UiBuilderAiService.class);
    private UsernamePasswordAuthenticationToken hop;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        UiBuilderTestStore store = new UiBuilderTestStore();
        hop = UiBuilderTestStore.login(store.person(1, "hop", "Hop Student"), "ROLE_USER", "ROLE_STUDENT");
        mvc = MockMvcBuilders.standaloneSetup(new UiBuilderAiApiRestController(ai, store.service, new UiBuilderRequestGuard(List.of(ORIGIN))))
                .setControllerAdvice(new UiBuilderExceptionHandler()).build();
    }

    private static MockHttpServletRequestBuilder fromPages(MockHttpServletRequestBuilder request) {
        return request.header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON);
    }

    @Test
    void saysWhatCanWriteAPageForThem() throws Exception {
        when(ai.writers(any())).thenReturn(new Writers(false, true, null));
        mvc.perform(fromPages(get(AI)).principal(hop)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ownKey").value(false)).andExpect(jsonPath("$.house").value(true))
                .andExpect(jsonPath("$.groq").doesNotExist());
        record Case(State state, String word) {}
        for (Case one : List.of(new Case(State.READY, "ready"), new Case(State.USED_UP, "used_up"), new Case(State.BUSY, "busy"))) {
            when(ai.writers(any())).thenReturn(new Writers(false, false, one.state()));
            mvc.perform(fromPages(get(AI)).principal(hop)).andExpect(jsonPath("$.groq").value(one.word()));
        }
    }

    @Test
    void askingAnswersAtOnceWithAnIdToAskAbout() throws Exception {
        when(ai.start(any(), eq("page"), eq("i"), eq("t"), eq(false))).thenReturn(new Started(new Answer("a1", UiBuilderAiService.State.WRITING, null, null), null));
        mvc.perform(fromPages(post(PATH)).principal(hop).content(BODY))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.id").value("a1"))
                .andExpect(jsonPath("$.state").value("writing"))
                .andExpect(jsonPath("$.answer").doesNotExist());
    }

    /** An editor from before Groq says nothing about it, and gets what it always got. */
    @Test
    void groqMayOnlyWriteWhenTheEditorSaysItToldThem() throws Exception {
        when(ai.start(any(), any(), any(), any(), eq(true))).thenReturn(new Started(new Answer("g1", UiBuilderAiService.State.WRITING, null, null), null));
        mvc.perform(fromPages(post(PATH)).principal(hop).content(BODY.replace("}", ",\"groq\":true}")))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.id").value("g1"));
    }

    @Test
    void anAnswerIsReadyFailedOrNotTheirs() throws Exception {
        when(ai.find(any(), eq("a1"))).thenReturn(Optional.of(new Answer("a1", UiBuilderAiService.State.READY, "{}", null)));
        when(ai.find(any(), eq("a2"))).thenReturn(Optional.of(new Answer("a2", UiBuilderAiService.State.FAILED, null, Reason.UNAVAILABLE)));
        mvc.perform(fromPages(get(PATH + "/a1")).principal(hop)).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ready")).andExpect(jsonPath("$.answer").value("{}"));
        mvc.perform(fromPages(get(PATH + "/a2")).principal(hop)).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("failed")).andExpect(jsonPath("$.reason").value("unavailable"));
        mvc.perform(fromPages(get(PATH + "/a3")).principal(hop)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("not_found"));
        when(ai.cancel(any(), eq("a1"))).thenReturn(true);
        mvc.perform(fromPages(delete(PATH + "/a1")).principal(hop)).andExpect(status().isNoContent());
        mvc.perform(fromPages(delete(PATH + "/a3")).principal(hop)).andExpect(status().isNotFound());
    }

    @Test
    void everyRefusalHasACodeTheEditorKnows() throws Exception {
        record Case(Refusal refusal, int status, String error) {}
        for (Case one : List.of(new Case(Refusal.INVALID, 400, "invalid_ai_request"), new Case(Refusal.STILL_WRITING, 409, "ai_still_writing"),
                new Case(Refusal.HOURLY_LIMIT, 429, "ai_hourly_limit"), new Case(Refusal.BUSY, 503, "ai_busy"))) {
            when(ai.start(any(), any(), any(), any(), eq(false))).thenReturn(new Started(null, one.refusal()));
            mvc.perform(fromPages(post(PATH)).principal(hop).content(BODY))
                    .andExpect(status().is(one.status())).andExpect(jsonPath("$.error").value(one.error()));
        }
    }

    @Test
    void onlyASignedInPersonOnAnOcsPageMayAsk() throws Exception {
        mvc.perform(fromPages(post(PATH)).content(BODY)).andExpect(status().isUnauthorized());
        mvc.perform(fromPages(get(AI))).andExpect(status().isUnauthorized());
        mvc.perform(get(AI).principal(hop)).andExpect(status().isForbidden());
        mvc.perform(post(PATH).principal(hop).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isForbidden());
        mvc.perform(get(PATH + "/a1").principal(hop)).andExpect(status().isForbidden());
        verifyNoInteractions(ai);
    }
}
