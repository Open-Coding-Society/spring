package com.open.spring.mvc.aiconnections;

import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.env.MockEnvironment;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;
import com.open.spring.mvc.person.PersonService;
import com.open.spring.system.ApplicationProperties;
import static com.open.spring.mvc.aiconnections.FakeHouseServer.chat;
import static com.open.spring.mvc.aiconnections.FakeHouseServer.fails;
import static com.open.spring.mvc.aiconnections.FakeHouseServer.lists;
import static com.open.spring.mvc.aiconnections.FakeHouseServer.ok;
import static com.open.spring.mvc.aiconnections.FakeHouseServer.status;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiGradingRouterTest {
    private static final AiPrompt GRADE = AiPrompt.grading("prompt", 0);
    private AiConnectionService connections;
    private AiProviderClient client;
    private AiHouseModelClient school;
    private AiGradingRouter router;
    private Person requester;
    @BeforeEach void setup() {
        connections = mock(AiConnectionService.class); client = mock(AiProviderClient.class);
        requester = mock(Person.class); when(requester.getId()).thenReturn(42L);
        school = mock(AiHouseModelClient.class);
        when(school.isAvailable()).thenReturn(true);
        when(client.isConfigured(any())).thenReturn(true);
        when(connections.credential(42, AiProvider.gemini)).thenReturn(Optional.of("personal-gemini"));
        when(connections.credential(42, AiProvider.groq)).thenReturn(Optional.of("personal-groq"));
        router = new AiGradingRouter(connections, client, school, "system-gemini", "system-groq");
    }
    @Test void personalGeminiSucceedsWithoutCallingOtherProviders() {
        when(client.generate(AiProvider.gemini, "personal-gemini", GRADE)).thenReturn("result");
        assertEquals("result", router.generate(GRADE, requester));
        verify(client, never()).generate(eq(AiProvider.groq), any(), any());
        verify(connections, never()).credential(42, AiProvider.groq);
        verifyNoInteractions(school);
    }
    @Test void liveRequestsTryPersonalThenHouseThenSystem() {
        when(school.generate(any(), eq(true), any())).thenThrow(new AiProviderFailure(true, "bad key", 401));
        when(client.generate(any(), any(), any())).thenThrow(new AiProviderFailure(true, "quota", 402));
        doReturn("result").when(client).generate(eq(AiProvider.groq), eq("system-groq"), any());
        for (AiPrompt prompt : List.of(GRADE, AiPrompt.rubric("rubric"), AiPrompt.json("hint"), AiPrompt.text("help"),
                AiPrompt.chat("coach", List.of(), "question"))) {
            assertEquals("result", router.generate(prompt, requester));
            var order = inOrder(client, school);
            order.verify(client).generate(AiProvider.gemini, "personal-gemini", prompt);
            order.verify(client).generate(AiProvider.groq, "personal-groq", prompt);
            order.verify(school).generate(eq(prompt), eq(true), any());
            order.verify(client).generate(AiProvider.gemini, "system-gemini", prompt);
            order.verify(client).generate(AiProvider.groq, "system-groq", prompt);
        }
    }
    @Test void missingPersonalGeminiUsesPersonalGroqBeforeSystemGemini() {
        when(connections.credential(42, AiProvider.gemini)).thenReturn(Optional.empty());
        when(client.generate(AiProvider.groq, "personal-groq", GRADE)).thenReturn("result");
        assertEquals("result", router.generate(GRADE, requester));
        verify(client, never()).generate(eq(AiProvider.gemini), any(), any());
        verifyNoInteractions(school);
    }
    @Test void schoolFirstOnlyLooksUpTheRequesterAfterAllSchoolOptionsFail() {
        // A batch or scan gives the house model its configured timeout, not the single-task budget.
        when(school.generate(eq(GRADE), eq(false), any())).thenThrow(new AiProviderFailure(true, "down"));
        when(client.generate(any(), any(), any())).thenThrow(new AiProviderFailure(true, "quota", 402));
        doReturn("result").when(client).generate(AiProvider.groq, "personal-groq", GRADE);

        assertEquals("result", router.generate(GRADE, requester, AiGradingRouter.Order.SCHOOL_FIRST, text -> text));
        var order = inOrder(school, client, connections);
        order.verify(school).generate(eq(GRADE), eq(false), any());
        order.verify(client).generate(AiProvider.gemini, "system-gemini", GRADE);
        order.verify(client).generate(AiProvider.groq, "system-groq", GRADE);
        order.verify(connections).credential(42, AiProvider.gemini);
        order.verify(client).generate(AiProvider.gemini, "personal-gemini", GRADE);
        order.verify(connections).credential(42, AiProvider.groq);
        order.verify(client).generate(AiProvider.groq, "personal-groq", GRADE);
    }
    /** Build with AI: the house gets the time a whole page takes it, and the school's keys are never used. */
    @Test void personalThenHouseNeverReachesTheSystemKeys() {
        when(school.generate(any(), eq(true), any())).thenReturn("result");
        when(client.generate(any(), any(), any())).thenThrow(new AiProviderFailure(true, "quota", 402));
        AiPrompt page = new AiPrompt(AiPrompt.Kind.JSON, "a page", 0, "", List.of(), Map.of(),
                Duration.ofSeconds(60), 0.3, Duration.ofMinutes(8), 2_800);
        assertEquals("result", router.generate(page, requester, AiGradingRouter.Order.PERSONAL_THEN_HOUSE, text -> text));
        var order = inOrder(client, school);
        order.verify(client).generate(AiProvider.gemini, "personal-gemini", page);
        order.verify(client).generate(AiProvider.groq, "personal-groq", page);
        order.verify(school).generate(argThat(asked -> asked.timeout().equals(Duration.ofMinutes(8))
                && asked.text().equals("a page")), eq(true), any());

        when(school.isAvailable()).thenReturn(false);
        assertFalse(router.houseAvailable());
        assertThrows(AiProviderFailure.class,
                () -> router.generate(page, requester, AiGradingRouter.Order.PERSONAL_THEN_HOUSE, text -> text));
        verify(client, never()).generate(any(), eq("system-gemini"), any());
        verify(client, never()).generate(any(), eq("system-groq"), any());
    }
    @Test void personalOnlyNeverReachesTheHouseOrSystemKeys() {
        when(client.generate(any(), any(), any())).thenThrow(new AiProviderFailure(true, "quota", 402));
        assertThrows(AiProviderFailure.class,
                () -> router.generate(GRADE, requester, AiGradingRouter.Order.PERSONAL_ONLY, text -> text));
        verify(client).generate(AiProvider.gemini, "personal-gemini", GRADE);
        verify(client).generate(AiProvider.groq, "personal-groq", GRADE);
        verify(client, never()).generate(any(), eq("system-gemini"), any());
        verify(client, never()).generate(any(), eq("system-groq"), any());
        verifyNoInteractions(school);
    }
    @Test void hasPersonalCredentialNeedsASavedKeyForAConfiguredModel() {
        assertTrue(router.hasPersonalCredential(requester));
        assertFalse(router.hasPersonalCredential(null));
        when(connections.credential(42, AiProvider.gemini)).thenReturn(Optional.empty());
        when(client.isConfigured(AiProvider.groq)).thenReturn(false);
        assertFalse(router.hasPersonalCredential(requester));
        verifyNoInteractions(school);
        verify(client, never()).generate(any(), any(), any());
    }
    @Test void schoolFirstDoesNotRetryASharedKey() {
        when(school.isAvailable()).thenReturn(false);
        when(connections.credential(42, AiProvider.gemini)).thenReturn(Optional.of("system-gemini"));
        when(client.generate(any(), any(), any())).thenThrow(new AiProviderFailure(true, "quota", 402));
        assertThrows(AiProviderFailure.class,
                () -> router.generate(GRADE, requester, AiGradingRouter.Order.SCHOOL_FIRST, text -> text));
        verify(client).generate(AiProvider.gemini, "system-gemini", GRADE);
    }
    @Test void schoolFirstStopsBeforeLookingUpPersonalKeysAfterARefusal() {
        when(school.generate(eq(GRADE), eq(false), any())).thenThrow(new AiProviderFailure(false, "refused"));
        assertFalse(assertThrows(AiProviderFailure.class,
                () -> router.generate(GRADE, requester, AiGradingRouter.Order.SCHOOL_FIRST, text -> text)).isOperational());
        verifyNoInteractions(connections, client);
    }
    @Test void refusalDoesNotSwitchToAnotherProvider() {
        when(client.generate(AiProvider.gemini, "personal-gemini", GRADE))
            .thenThrow(new AiProviderFailure(false, "Declined"));
        assertFalse(assertThrows(AiProviderFailure.class, () -> router.generate(GRADE, requester)).isOperational());
        verify(client, never()).generate(eq(AiProvider.groq), any(), any());
        verifyNoInteractions(school);
    }
    @Test void systemGradingAndRubricsNeverLookUpPersonalKeysEvenWithARequesterAvailable() {
        when(connections.currentRequester()).thenReturn(requester);
        when(school.generate(any(), eq(false), any())).thenThrow(new AiProviderFailure(true, "down"));
        when(client.generate(eq(AiProvider.gemini), eq("system-gemini"), any())).thenThrow(new AiProviderFailure(true, "quota"));
        when(client.generate(eq(AiProvider.groq), eq("system-groq"), any())).thenReturn("result");
        for (AiPrompt prompt : List.of(AiPrompt.grading("prompt", 7), AiPrompt.rubric("rubric"), AiPrompt.text("batch"))) {
            assertEquals("result", router.generate(prompt, null));
            var order = inOrder(school, client);
            order.verify(school).generate(eq(prompt), eq(false), any());
            order.verify(client).generate(AiProvider.gemini, "system-gemini", prompt);
            order.verify(client).generate(AiProvider.groq, "system-groq", prompt);
        }
        verifyNoInteractions(connections);
    }
    @Test void aManuallyStartedFrqBatchNeverSpendsPersonalQuotaOrExportsAFailedGrade() {
        when(connections.currentRequester()).thenReturn(requester);
        var people = mock(PersonJpaRepository.class);
        when(people.findAll()).thenReturn(List.of(requester));
        when(requester.getGradesJson()).thenReturn(List.of(Map.of(
                "assignment", "https://example.test/question", "submission", "https://example.test/work")));
        when(school.generate(any(), eq(false), any())).thenThrow(new AiProviderFailure(true, "down"));
        when(client.generate(any(), any(), any())).thenThrow(new AiProviderFailure(true, "quota"));

        new PersonService(people, router).gradeAllPending();

        var order = inOrder(school, client);
        order.verify(school).generate(any(), eq(false), any());
        order.verify(client).generate(eq(AiProvider.gemini), eq("system-gemini"), any());
        order.verify(client).generate(eq(AiProvider.groq), eq("system-groq"), any());
        verifyNoInteractions(connections);
    }
    @Test void aBatchTellsHowManyItemsFailedSoNoFailureLooksLikeASuccess() {
        when(connections.currentRequester()).thenReturn(requester);
        var people = mock(PersonJpaRepository.class);
        when(people.findAll()).thenReturn(List.of(requester));
        when(requester.getGradesJson()).thenReturn(List.of(
                Map.of("assignment", "https://example.test/question", "submission", "https://example.test/work"),
                Map.of("assignment", "not a link", "submission", "https://example.test/other")));
        when(school.generate(any(), eq(false), any())).thenThrow(new AiProviderFailure(true, "down"));
        when(client.generate(any(), any(), any())).thenThrow(new AiProviderFailure(true, "quota"));

        var result = new PersonService(people, router).gradeAllPending();

        assertEquals(0, result.graded());
        assertEquals(1, result.failed());
    }
    @Test void identicalPersonalAndSystemKeysAreAttemptedOnlyOnce() {
        router = new AiGradingRouter(connections, client, "personal-gemini", "personal-groq");
        when(client.generate(any(), any(), any())).thenThrow(new AiProviderFailure(true, "Unavailable"));
        assertThrows(AiProviderFailure.class, () -> router.generate(GRADE, requester));
        verify(client).generate(AiProvider.gemini, "personal-gemini", GRADE);
        verify(client).generate(AiProvider.groq, "personal-groq", GRADE);
    }
    @Test void forPersonUsesTheHouseBeforeTheSchoolWhenThePersonHasNoKey() {
        when(connections.credential(anyLong(), any())).thenReturn(Optional.empty());
        when(school.generate(eq(GRADE), eq(true), any())).thenReturn("answer");
        assertEquals("answer", router.generate(GRADE, requester));
        verify(client, never()).generate(any(), any(), any());
    }
    @Test void forPersonStopsWhenTheHouseRefuses() {
        when(connections.credential(anyLong(), any())).thenReturn(Optional.empty());
        when(school.generate(eq(GRADE), eq(true), any())).thenThrow(new AiProviderFailure(false, "refused"));
        assertFalse(assertThrows(AiProviderFailure.class, () -> router.generate(GRADE, requester)).isOperational());
        verify(client, never()).generate(any(), any(), any());
    }
    @Test void noPersonalStorageStillAllowsExistingSystemGrading() {
        when(connections.credential(anyLong(), any())).thenReturn(Optional.empty());
        when(school.isAvailable()).thenReturn(false);
        when(client.generate(AiProvider.gemini, "system-gemini", GRADE)).thenReturn("result");
        assertEquals("result", router.generate(GRADE, requester));
    }
    @Test void noKeysFailsWithSanitizedSavedSubmissionMessage() {
        when(connections.credential(anyLong(), any())).thenReturn(Optional.empty());
        router = new AiGradingRouter(connections, client, "", "");
        assertTrue(assertThrows(AiProviderFailure.class, () -> router.generate(GRADE, requester))
            .getMessage().contains("remains saved"));
        verify(client, never()).generate(any(), any(), any());
    }
    @Test void overflowingResultSkipsBothGroqCredentialsAndRetainsFallbackOrder() {
        AiPrompt large = AiPrompt.grading("prompt", 18);
        when(school.generate(eq(large), eq(true), any())).thenThrow(new AiProviderFailure(true, "too complex"));
        when(client.generate(eq(AiProvider.gemini), any(), eq(large)))
            .thenThrow(new AiProviderFailure(true, "Unavailable"));
        assertThrows(AiProviderFailure.class, () -> router.generate(large, requester));
        verify(client, never()).generate(eq(AiProvider.groq), any(), any());
        var order = inOrder(client, school);
        order.verify(client).generate(AiProvider.gemini, "personal-gemini", large);
        order.verify(school).generate(eq(large), eq(true), any());
        order.verify(client).generate(AiProvider.gemini, "system-gemini", large);
    }

    /**
     * The house model through the router: which requests get a waiting user's time limit, and which
     * house failures move on to the school's keys. The client's own rules are in AiHouseModelClientTest
     * and its settings in AiHouseSettingsRepositoryTest.
     */
    @Nested
    class HouseModel {
        private SingleConnectionDataSource source;
        private AiHouseSettingsRepository settings;
        private FakeHouseServer server;
        private AiHouseModelClient house;

        @BeforeEach void setupHouse() {
            source = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
            settings = settings(ApplicationProperties.environment());
            server = new FakeHouseServer();
            house = houseClient(settings);
        }
        @AfterEach void closeHouse() { source.destroy(); }

        private AiHouseSettingsRepository settings(MockEnvironment environment) {
            var repository = new AiHouseSettingsRepository(new JdbcTemplate(source), source,
                new AiKeyCipher(Base64.getEncoder().encodeToString(new byte[32])), environment);
            repository.run(null);
            return repository;
        }
        private AiHouseModelClient houseClient(AiHouseSettingsRepository repository) {
            var made = new AiHouseModelClient(repository, new ObjectMapper(), server.http);
            made.setClock(server.clock);
            return made;
        }
        private void configure() {
            settings.save(new AiHouseSettingsRepository.Changes(true, "22:00", "06:00", "America/Los_Angeles",
                "CUSTOM", "http://gpu.test:11434/v1/", 600, null, false), "toby");
        }
        private AiGradingRouter routerWithHouse(String systemGroqKey) {
            return new AiGradingRouter(connections, client, house, "system-gemini", systemGroqKey);
        }

        @Test void onlyASingleTaskSomeoneStartedGetsTheShortTimeLimit() {
            configure();
            server.on("list", ok(lists("qwen"))).on("chat:qwen", ok(chat("answer")));
            when(connections.credential(anyLong(), any())).thenReturn(Optional.empty());
            var withHouse = routerWithHouse("system-groq");
            assertEquals("answer", withHouse.generate(GRADE, requester));
            assertEquals("answer", withHouse.generate(GRADE, null));
            assertEquals("answer", withHouse.generate(GRADE, requester, AiGradingRouter.Order.SCHOOL_FIRST, text -> text));
            // A batch or scan an admin started waits like night grading, with the configured timeout.
            assertEquals(List.of(Duration.ofSeconds(15), Duration.ofSeconds(600), Duration.ofSeconds(600)),
                server.requests("chat:qwen").stream().map(request -> request.timeout().orElseThrow()).toList());
            verify(client, never()).generate(any(), any(), any());
        }
        @Test void ocsNeedsOnlyAKeyAndAsksTheModelItListsFirst() {
            var env = ApplicationProperties.environment().withProperty("AI_HOUSE_API_KEY", "test-key");
            var repository = settings(env);
            var current = repository.current();
            assertEquals(AiHouseSettingsRepository.Preset.OCS_INTELLIGENCE, current.preset());
            assertEquals(env.getRequiredProperty("ai.house.ocs.url"), current.baseUrl());
            var preset = repository.presets().stream().filter(p -> current.preset().name().equals(p.get("id")))
                    .findFirst().orElseThrow();
            assertEquals(current.baseUrl(), preset.get("url"));

            server.on("list", ok(lists("inkling2-mini:26b", "qwen4:35b-a3b")))
                .on("chat:inkling2-mini:26b", ok(chat("answer")));
            var system = new AiGradingRouter(connections, client, houseClient(repository), "system-gemini", "");
            assertEquals("answer", system.generate(GRADE, null));
            assertEquals(List.of("list", "chat:inkling2-mini:26b"), server.routes());
            assertEquals(current.baseUrl() + "/models", server.last("list").uri().toString());
            assertEquals(current.baseUrl() + "/chat/completions", server.last("chat:inkling2-mini:26b").uri().toString());
            for (HttpRequest request : server.requests()) {
                assertEquals("Bearer test-key", request.headers().firstValue("Authorization").orElseThrow());
            }
            verifyNoInteractions(client, connections);
        }
        @Test void routerWithoutHouseClientUsesSystemGemini() {
            var system = new AiGradingRouter(connections, client, "system-gemini", "system-groq");
            when(client.generate(AiProvider.gemini, "system-gemini", GRADE)).thenReturn("cloud");
            assertEquals("cloud", system.generate(GRADE, null));
        }
        @Test void missingOcsKeySkipsTheHouseWithoutSendingWork() {
            assertTrue(house.keyMissing());
            assertFalse(house.isConfigured());
            when(client.generate(AiProvider.gemini, "system-gemini", GRADE)).thenReturn("cloud");
            assertEquals("cloud", routerWithHouse("").generate(GRADE, null));
            assertThrows(AiProviderFailure.class, () -> house.generate("prompt"));
            assertEquals(List.of(), server.routes());
        }
        @ParameterizedTest @ValueSource(ints = {400, 403, 422})
        void aPolicyRefusalStopsBeforeAnotherHouseModelOrTheCloud(int httpStatus) {
            configure();
            server.on("list", ok(lists("qwen", "bonsai")))
                .on("chat:qwen", status(httpStatus, "{\"error\":{\"code\":\"content_policy_violation\"}}"));
            var overnight = routerWithHouse("system-groq");
            assertFalse(assertThrows(AiProviderFailure.class, () -> overnight.generate(GRADE, null)).isOperational());
            assertEquals(List.of("list", "chat:qwen"), server.routes());
            verifyNoInteractions(client, connections);
        }
        @Test void aContextOverflowOnEveryModelMovesToTheSchoolAndLeavesTheServerInService() {
            configure();
            String overflow = "{\"error\":{\"code\":\"context_length_exceeded\"}}";
            server.on("list", ok(lists("small", "large")))
                .on("chat:small", status(400, overflow)).on("chat:large", status(400, overflow));
            when(client.generate(AiProvider.gemini, "system-gemini", GRADE)).thenReturn("answer");
            assertEquals("answer", routerWithHouse("system-groq").generate(GRADE, null));
            // A larger model may hold the input, so each is tried once; none is resent without JSON mode.
            assertEquals(List.of("list", "chat:small", "chat:large"), server.routes());
            assertTrue(house.isAvailable());
            verifyNoInteractions(connections);
        }
        @Test void anUnusableAnswerTriesTheNextHouseModelBeforeTheSchoolKeys() {
            configure();
            server.on("list", ok(lists("qwen", "bonsai")))
                .on("chat:qwen", ok(chat("{\"unrelated\":true}")))
                .on("chat:bonsai", ok(chat("{\"hint\":\"Look at line 3\"}")));
            var mapper = new ObjectMapper();
            String hint = routerWithHouse("system-groq").generate(AiPrompt.json("hint"), null, text -> {
                String result = AiAnswer.jsonObject(mapper, text).path("hint").asText();
                if (result.isBlank()) throw new AiProviderFailure.InvalidAnswer("Missing hint");
                return result;
            });
            assertEquals("Look at line 3", hint);
            assertEquals(List.of("list", "chat:qwen", "chat:bonsai"), server.routes());
            verifyNoInteractions(connections, client);
        }
        @ParameterizedTest @ValueSource(strings = {"  ", "<think>analysis only</think>", "<think>unfinished"})
        void aReplyWithoutAnAnswerTriesTheNextHouseModelEvenForPlainText(String reply) {
            configure();
            server.on("list", ok(lists("qwen", "bonsai")))
                .on("chat:qwen", ok(chat(reply))).on("chat:bonsai", ok(chat("Final answer")));
            assertEquals("Final answer", routerWithHouse("system-groq").generate(AiPrompt.text("help"), null));
            assertEquals(List.of("list", "chat:qwen", "chat:bonsai"), server.routes());
            verifyNoInteractions(connections, client);
        }
        @Test void backgroundWorkThatTimesOutChecksTheOtherModelsAndThenSkipsTheServer() {
            configure();
            server.on("list", ok(lists("qwen", "bonsai")))
                .on("chat:qwen", fails(new HttpTimeoutException("slow")))
                .on("probe:bonsai", fails(new HttpTimeoutException("slow")));
            when(client.generate(AiProvider.gemini, "system-gemini", GRADE)).thenReturn("cloud");
            var overnight = routerWithHouse("system-groq");
            assertEquals("cloud", overnight.generate(GRADE, null));
            assertEquals(AiHouseHealth.Trouble.NOT_RESPONDING, house.trouble());
            assertEquals("cloud", overnight.generate(GRADE, null));
            // One full timeout and one short check, then nothing until the server's check is due.
            assertEquals(List.of("list", "chat:qwen", "probe:bonsai"), server.routes());
        }
        @Test void anInvalidServerUrlStillLetsTheSchoolWriteAnOvernightRubric() {
            var invalid = houseClient(settings(ApplicationProperties.environment().withProperty("AI_HOUSE_URL", "bad URL")));
            var overnight = new AiGradingRouter(connections, client, invalid, "system-gemini", "");
            when(client.generate(AiProvider.gemini, "system-gemini", AiPrompt.rubric("prompt"))).thenReturn("rubric");
            assertEquals("rubric", overnight.generate(AiPrompt.rubric("prompt"), null));
            assertEquals(List.of(), server.routes());
            verifyNoInteractions(connections);
        }
    }
}
