package com.open.spring.mvc.aiconnections;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.env.MockEnvironment;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;
import com.open.spring.mvc.person.PersonService;
import com.open.spring.system.ApplicationProperties;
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

    /** Night grading: the self-hosted model path, its client, and its settings. */
    @Nested
    class HouseModel {
        private SingleConnectionDataSource source;
        private AiHouseSettingsRepository settings;
        private HttpClient http;
        private HttpResponse<String> response;
        private AiHouseModelClient house;

        @SuppressWarnings("unchecked")
        @BeforeEach void setupHouse() throws Exception {
            source = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
            settings = settings(ApplicationProperties.environment());
            http = mock(HttpClient.class); response = mock(HttpResponse.class);
            when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
            when(response.statusCode()).thenReturn(200);
            house = new AiHouseModelClient(settings, new ObjectMapper(), http);
        }
        @AfterEach void closeHouse() { source.destroy(); }

        private AiHouseSettingsRepository settings(MockEnvironment environment) {
            var repository = new AiHouseSettingsRepository(new JdbcTemplate(source), source,
                new AiKeyCipher(Base64.getEncoder().encodeToString(new byte[32])), environment);
            repository.run(null);
            return repository;
        }
        private AiHouseSettingsRepository.Changes changes(String preset, String url, String primary, String backup,
                String key, boolean clearKey) {
            return new AiHouseSettingsRepository.Changes(true, "22:00", "06:00", "America/Los_Angeles", preset,
                url, primary, backup, 600, key, clearKey);
        }
        private void configure() {
            settings.save(changes("CUSTOM", "http://gpu.test:11434/v1/", "qwen3:32b", "gemma4:27b", null, false), "toby");
        }
        private String chat(String content) {
            return "{\"choices\":[{\"message\":{\"content\":" + com.fasterxml.jackson.databind.node.TextNode.valueOf(content)
                + "},\"finish_reason\":\"stop\"}]}";
        }

        @Test void interactiveTimeoutIsBoundedButTheBacklogKeepsTheConfiguredTimeout() throws Exception {
            configure();
            when(response.body()).thenReturn(chat("answer"));
            when(connections.credential(anyLong(), any())).thenReturn(Optional.empty());
            var both = new AiGradingRouter(connections, client, house, "system-gemini", "system-groq");
            assertEquals("answer", both.generate(GRADE, requester));
            assertEquals("answer", both.generate(GRADE, null));
            var requests = ArgumentCaptor.forClass(HttpRequest.class);
            verify(http, times(2)).send(requests.capture(), any());
            assertTrue(requests.getAllValues().getFirst().timeout().orElseThrow().toMillis() <= 15_000);
            assertEquals(600, requests.getAllValues().getLast().timeout().orElseThrow().toSeconds());
            verify(client, never()).generate(any(), any(), any());
        }
        @Test void onlyAKeyIsNeededForTheConfiguredOcsModelsAndQueuePreset() throws Exception {
            var env = ApplicationProperties.environment().withProperty("AI_HOUSE_API_KEY", "test-key");
            var repository = settings(env);
            var current = repository.current();
            assertEquals(AiHouseSettingsRepository.Preset.OCS_INTELLIGENCE, current.preset());
            assertEquals(env.getRequiredProperty("ai.house.ocs.url"), current.baseUrl());
            assertEquals(List.of(env.getRequiredProperty("ai.house.ocs.models").split(",")), current.models());
            var preset = repository.presets().stream().filter(p -> current.preset().name().equals(p.get("id")))
                    .findFirst().orElseThrow();
            assertEquals(current.baseUrl(), preset.get("url"));
            assertEquals(current.primaryModel(), preset.get("primaryModel"));
            assertEquals(current.backupModel(), preset.get("backupModel"));

            var ocs = new AiHouseModelClient(repository, new ObjectMapper(), http);
            when(response.body()).thenReturn(chat("answer"));
            var system = new AiGradingRouter(connections, client, ocs, "system-gemini", "");
            assertEquals("answer", system.generate(GRADE, null));
            var request = ArgumentCaptor.forClass(HttpRequest.class);
            verify(http).send(request.capture(), any());
            assertEquals(current.baseUrl() + "/chat/completions", request.getValue().uri().toString());
            assertEquals("Bearer test-key", request.getValue().headers().firstValue("Authorization").orElseThrow());
            verifyNoInteractions(client, connections);
        }
        @Test void routerWithoutHouseClientUsesSystemGemini() {
            var system = new AiGradingRouter(connections, client, "system-gemini", "system-groq");
            when(client.generate(AiProvider.gemini, "system-gemini", GRADE)).thenReturn("cloud");
            assertEquals("cloud", system.generate(GRADE, null));
        }
        @Test void missingOcsKeySkipsTheHouseWithoutSendingWork() throws Exception {
            assertTrue(house.keyMissing());
            assertFalse(house.isConfigured());
            var system = new AiGradingRouter(connections, client, house, "system-gemini", "");
            when(client.generate(AiProvider.gemini, "system-gemini", GRADE)).thenReturn("cloud");
            assertEquals("cloud", system.generate(GRADE, null));
            assertThrows(AiProviderFailure.class, () -> house.generate("prompt"));
            verify(http, never()).send(any(), any());
        }
        @Test void envDefaultsConfigureACustomServer() {
            var fromEnv = settings(ApplicationProperties.environment().withProperty("AI_HOUSE_URL", "http://gpu.test/v1")
                    .withProperty("AI_HOUSE_MODELS", "qwen3:32b,gemma4:27b").withProperty("AI_HOUSE_API_KEY", "env-key"));
            var current = fromEnv.current();
            assertEquals(AiHouseSettingsRepository.Preset.CUSTOM, current.preset());
            assertEquals(java.util.List.of("qwen3:32b", "gemma4:27b"), current.models());
            assertTrue(current.apiKeySet());
            assertEquals("env-key", fromEnv.apiKey());
        }
        @Test void deploymentCanReplaceBothOcsModelsWithOneAndOverrideTheSchedule() {
            var env = ApplicationProperties.environment().withProperty("AI_HOUSE_PRESET", "ocs_intelligence")
                    .withProperty("AI_HOUSE_URL", "https://gpu.test/v1/").withProperty("AI_HOUSE_MODELS", "only")
                    .withProperty("NIGHT_GRADING_ENABLED", "false").withProperty("AI_HOUSE_TIMEOUT_SECONDS", "75");
            var current = settings(env).current();
            assertEquals(AiHouseSettingsRepository.Preset.OCS_INTELLIGENCE, current.preset());
            assertEquals("https://gpu.test/v1", current.baseUrl());
            assertEquals(List.of("only"), current.models());
            assertFalse(current.enabled());
            assertEquals(75, current.timeoutSeconds());
        }
        @Test void safetyRefusalDoesNotTryTheBackupHouseModel() throws Exception {
            configure();
            when(response.body()).thenReturn("{\"choices\":[{\"finish_reason\":\"content_filter\"}]}");
            assertFalse(assertThrows(AiProviderFailure.class, () -> house.generate("prompt")).isOperational());
            verify(http, times(1)).send(any(), any());
        }
        @ParameterizedTest @ValueSource(ints = {400, 403, 422})
        void housePolicyErrorNeverFallsThroughToBackupOrCloud(int status) throws Exception {
            configure();
            when(response.statusCode()).thenReturn(status);
            when(response.body()).thenReturn("{\"error\":{\"code\":\"content_policy_violation\"}}");
            var overnight = new AiGradingRouter(connections, client, house, "system-gemini", "system-groq");
            assertFalse(assertThrows(AiProviderFailure.class, () -> overnight.generate(GRADE, null)).isOperational());
            verify(http, times(1)).send(any(), any());
            verifyNoInteractions(client, connections);
        }
        @Test void sendsOneUserMessageWithJsonModeAndStripsThinking() throws Exception {
            configure();
            when(response.body()).thenReturn(chat("<think>maybe {\"score\": 0}</think>\n{\"score\": 0.9}"));
            var reply = house.generate("grade this");
            assertEquals("qwen3:32b", reply.model());
            assertEquals("{\"score\": 0.9}", reply.text());
            var captor = ArgumentCaptor.forClass(HttpRequest.class);
            verify(http).send(captor.capture(), any());
            assertEquals("http://gpu.test:11434/v1/chat/completions", captor.getValue().uri().toString());
            assertEquals(600, captor.getValue().timeout().orElseThrow().toSeconds());
            assertTrue(captor.getValue().headers().firstValue("Authorization").isEmpty());
        }
        @Test void plainTextRequestsDoNotAskForJson() throws Exception {
            configure();
            when(response.body()).thenReturn(chat("Score 0.9 - Strong"));
            house.generate(AiPrompt.rubric("write a rubric"), false, AiHouseModelClient.Reply::text);
            var captor = ArgumentCaptor.forClass(HttpRequest.class);
            verify(http).send(captor.capture(), any());
            var published = new java.util.concurrent.atomic.AtomicReference<String>();
            captor.getValue().bodyPublisher().orElseThrow().subscribe(new java.util.concurrent.Flow.Subscriber<>() {
                public void onSubscribe(java.util.concurrent.Flow.Subscription s) { s.request(Long.MAX_VALUE); }
                public void onNext(java.nio.ByteBuffer b) {
                    published.set(java.nio.charset.StandardCharsets.UTF_8.decode(b).toString());
                }
                public void onError(Throwable t) { }
                public void onComplete() { }
            });
            assertFalse(published.get().contains("response_format"));
        }
        @Test void unsupportedJsonModeIsRetriedWithoutIt() throws Exception {
            configure();
            when(response.statusCode()).thenReturn(400, 200);
            when(response.body()).thenReturn("{\"error\":{\"message\":\"response_format not supported\"}}", chat("{\"score\":1}"));
            assertEquals("{\"score\":1}", house.generate("prompt").text());
            verify(http, times(2)).send(any(), any());
        }
        @Test void backupModelAnswersWhenThePrimaryFails() throws Exception {
            configure();
            when(response.statusCode()).thenReturn(500, 200);
            when(response.body()).thenReturn(chat("{\"score\":1}"));
            assertEquals("gemma4:27b", house.generate("prompt").model());
        }
        @Test void invalidPrimaryAnswerTriesTheConfiguredHouseBackupBeforeSchoolKeys() throws Exception {
            configure();
            when(response.body()).thenReturn(chat("{\"unrelated\":true}"), chat("{\"hint\":\"Look at line 3\"}"));
            var both = new AiGradingRouter(connections, client, house, "system-gemini", "system-groq");
            var mapper = new ObjectMapper();
            String hint = both.generate(AiPrompt.json("hint"), null, text -> {
                String result = AiAnswer.jsonObject(mapper, text).path("hint").asText();
                if (result.isBlank()) throw new AiProviderFailure.InvalidAnswer("Missing hint");
                return result;
            });
            assertEquals("Look at line 3", hint);
            verify(http, times(2)).send(any(), any());
            verifyNoInteractions(connections, client);
        }
        @ParameterizedTest @ValueSource(strings = {"  ", "<think>analysis only</think>", "<think>unfinished"})
        void aHouseReplyWithoutAnAnswerFallsThroughEvenForPlainText(String reply) throws Exception {
            configure();
            when(response.body()).thenReturn(chat(reply), chat("Final answer"));
            var system = new AiGradingRouter(connections, client, house, "system-gemini", "system-groq");
            assertEquals("Final answer", system.generate(AiPrompt.text("help"), null));
            verify(http, times(2)).send(any(), any());
            verifyNoInteractions(connections, client);
        }
        @Test void billingFailureOnTheHousePrimaryTriesItsBackup() throws Exception {
            configure();
            when(response.statusCode()).thenReturn(402, 200);
            when(response.body()).thenReturn(chat("answer"));
            assertEquals("gemma4:27b", house.generate("prompt").model());
            verify(http, times(2)).send(any(), any());
        }
        @Test void houseContextOverflowAdvancesToTheSchoolInsteadOfResendingTheSameInput() throws Exception {
            settings.save(changes("OCS_INTELLIGENCE", "https://gpu.test/v1", "small", "", "test-key", false), "admin");
            when(response.statusCode()).thenReturn(400);
            when(response.body()).thenReturn("{\"error\":{\"code\":\"context_length_exceeded\"}}");
            when(client.generate(AiProvider.gemini, "system-gemini", GRADE)).thenReturn("answer");
            var system = new AiGradingRouter(connections, client, house, "system-gemini", "system-groq");

            assertEquals("answer", system.generate(GRADE, null));
            verify(http, times(1)).send(any(), any());
            verifyNoInteractions(connections);
        }
        @Test void invalidHouseServerSettingStillAllowsAnOvernightRubricFromTheSchool() {
            var invalid = new AiHouseModelClient(settings(ApplicationProperties.environment()
                    .withProperty("AI_HOUSE_URL", "bad URL").withProperty("AI_HOUSE_MODELS", "qwen")), new ObjectMapper(), http);
            var overnight = new AiGradingRouter(connections, client, invalid, "system-gemini", "");
            when(client.generate(AiProvider.gemini, "system-gemini", AiPrompt.rubric("prompt"))).thenReturn("rubric");

            assertEquals("rubric", overnight.generate(AiPrompt.rubric("prompt"), null));
            verifyNoInteractions(http, connections);
        }
        @Test void aSingleTaskTimeoutTriesTheBackupAndLeavesTheServerInService() throws Exception {
            configure();
            when(http.send(any(HttpRequest.class), any())).thenThrow(new HttpTimeoutException("slow"));
            assertTrue(assertThrows(AiProviderFailure.class,
                    () -> house.generate(GRADE, true, AiHouseModelClient.Reply::text)).isOperational());
            verify(http, times(2)).send(any(), any());
            assertTrue(house.isAvailable()); // Big work can outlast 15 seconds on a healthy server.
        }
        @Test void backgroundWorkThatTimesOutTakesTheServerOutOfServiceWithoutWaitingOnTheBackup() throws Exception {
            configure();
            when(http.send(any(HttpRequest.class), any())).thenThrow(new HttpTimeoutException("slow"));
            when(client.generate(AiProvider.gemini, "system-gemini", GRADE)).thenReturn("cloud");
            var overnight = new AiGradingRouter(connections, client, house, "system-gemini", "system-groq");

            assertEquals("cloud", overnight.generate(GRADE, null));
            assertEquals(AiHouseHealth.Trouble.NOT_RESPONDING, house.trouble());
            assertEquals("cloud", overnight.generate(GRADE, null));
            verify(http, times(1)).send(any(), any()); // One long wait, not one per submission.
        }
        @ParameterizedTest @CsvSource({"502, UNREACHABLE", "503, UNREACHABLE", "504, NOT_RESPONDING"})
        void gatewayErrorsTakeTheServerOutOfService(int status, AiHouseHealth.Trouble trouble) throws Exception {
            configure();
            when(response.statusCode()).thenReturn(status);
            when(response.body()).thenReturn("<html>Bad Gateway</html>");
            assertEquals(status, assertThrows(AiProviderFailure.class, () -> house.generate("prompt")).getHttpStatus());
            assertEquals(trouble, house.trouble());
            verify(http, times(1)).send(any(), any());
        }
        @Test void anOutOfServiceServerReturnsOnlyWhenADueCheckAnswers() throws Exception {
            configure();
            when(http.send(any(HttpRequest.class), any())).thenThrow(new java.net.ConnectException("refused"));
            Instant start = Instant.parse("2026-03-02T15:00:00Z");
            house.setClock(Clock.fixed(start, ZoneOffset.UTC));
            assertThrows(AiProviderFailure.class, () -> house.generate("prompt"));
            assertEquals(start.plus(Duration.ofMinutes(10)), house.downUntil());
            house.checkIfDue();
            verify(http, times(1)).send(any(), any()); // Not due yet.

            Instant firstCheck = start.plus(Duration.ofMinutes(10));
            house.setClock(Clock.fixed(firstCheck, ZoneOffset.UTC));
            house.checkIfDue();
            verify(http, times(2)).send(any(), any());
            assertFalse(house.isAvailable());
            assertEquals(firstCheck.plus(Duration.ofMinutes(20)), house.downUntil());

            doReturn(response).when(http).send(any(HttpRequest.class), any());
            when(response.body()).thenReturn(chat("OK"));
            house.setClock(Clock.fixed(house.downUntil(), ZoneOffset.UTC));
            house.checkIfDue();
            assertTrue(house.isAvailable());
            assertEquals(2, house.health().strikes());
            var check = ArgumentCaptor.forClass(HttpRequest.class);
            verify(http, times(3)).send(check.capture(), any());
            assertEquals(60, check.getValue().timeout().orElseThrow().toSeconds());
            assertTrue(published(check.getValue()).contains("\"max_tokens\":1"));

            house.generate("prompt");
            assertEquals(0, house.health().strikes()); // Real work answered.
        }
        @Test void anAdminResetReturnsTheServerAtOnce() throws Exception {
            configure();
            when(http.send(any(HttpRequest.class), any())).thenThrow(new java.net.ConnectException("refused"));
            assertThrows(AiProviderFailure.class, () -> house.generate("prompt"));
            assertFalse(house.isAvailable());
            assertThrows(AiProviderFailure.class, () -> house.generate("prompt"));
            verify(http, times(1)).send(any(), any());
            house.resetBreaker();
            assertTrue(house.isAvailable());
            assertEquals(0, house.health().strikes());
        }
        private String published(HttpRequest request) {
            var body = new java.util.concurrent.atomic.AtomicReference<String>();
            request.bodyPublisher().orElseThrow().subscribe(new java.util.concurrent.Flow.Subscriber<>() {
                public void onSubscribe(java.util.concurrent.Flow.Subscription s) { s.request(Long.MAX_VALUE); }
                public void onNext(java.nio.ByteBuffer b) {
                    body.set(java.nio.charset.StandardCharsets.UTF_8.decode(b).toString());
                }
                public void onError(Throwable t) { }
                public void onComplete() { }
            });
            return body.get();
        }
        @Test void listModelsReadsOpenAiAndOllamaShapes() throws Exception {
            when(response.body()).thenReturn("{\"data\":[{\"id\":\"qwen3:32b\"},{\"id\":\"gemma4:27b\"}]}",
                "{\"models\":[{\"name\":\"llama\"}]}");
            assertEquals(java.util.List.of("qwen3:32b", "gemma4:27b"), house.listModels("http://gpu.test/v1/", "k").models());
            assertEquals(java.util.List.of("llama"), house.listModels("http://gpu.test/v1", null).models());
            var captor = ArgumentCaptor.forClass(HttpRequest.class);
            verify(http, times(2)).send(captor.capture(), any());
            assertEquals("http://gpu.test/v1/models", captor.getAllValues().get(0).uri().toString());
            assertEquals("Bearer k", captor.getAllValues().get(0).headers().firstValue("Authorization").orElseThrow());
            assertThrows(AiProviderFailure.class, () -> house.listModels("file:///etc/passwd", null));
        }
        @Test void savedSettingsWinOverDefaultsAndResetRestoresThem() {
            var defaults = settings.current();
            configure();
            var current = settings.current();
            assertEquals("http://gpu.test:11434/v1", current.baseUrl());
            assertEquals("saved", current.sources().get("base_url"));
            assertEquals("toby", current.updatedBy());
            settings.reset("toby");
            assertEquals(defaults, settings.current());
        }
        @Test void presetUrlIsADefaultTheAdminCanChange() {
            // In Docker, localhost is the container, so the preset's URL must not be forced.
            settings.save(changes("OLLAMA", "http://gpu.test:11434/v1/", "qwen3:32b", "", null, false), "toby");
            assertEquals("http://gpu.test:11434/v1", settings.current().baseUrl());
            settings.save(changes("NONE", "http://ignored.test/v1", "qwen3:32b", "", null, false), "toby");
            assertEquals("", settings.current().baseUrl());
        }
        @Test void apiKeyIsStoredEncryptedAndNeverInTheSettings() throws Exception {
            settings.save(changes("CUSTOM", "http://gpu.test/v1", "qwen", "", "secret-key", false), "toby");
            String stored = new JdbcTemplate(source).queryForObject(
                "SELECT setting_value FROM ai_house_settings WHERE name = 'api_key'", String.class);
            assertFalse(stored.contains("secret-key"));
            assertEquals("secret-key", settings.apiKey());
            assertTrue(settings.current().apiKeySet());
            assertFalse(new ObjectMapper().writeValueAsString(settings.current()).contains("secret-key"));
            settings.save(changes("CUSTOM", "http://gpu.test/v1", "qwen", "", "", false), "toby");
            assertEquals("secret-key", settings.apiKey()); // Blank keeps it.
            settings.save(changes("CUSTOM", "http://gpu.test/v1", "qwen", "", null, true), "toby");
            assertEquals("", settings.apiKey());
        }
        @Test void keyIsRefusedWithoutAnEncryptionKey() {
            var noCipher = new AiHouseSettingsRepository(new JdbcTemplate(source), source, new AiKeyCipher(""),
                ApplicationProperties.environment());
            noCipher.run(null);
            var e = assertThrows(AiConnectionException.class,
                () -> noCipher.save(changes("CUSTOM", "http://gpu.test/v1", "qwen", "", "secret", false), "toby"));
            assertEquals(409, e.getStatus());
        }
        @Test void validationRejectsBadInput() {
            assertNotNull(AiHouseSettingsRepository.validate(changes("CUSTOM", "ftp://x", "qwen", "", null, false)));
            assertNotNull(AiHouseSettingsRepository.validate(changes("CUSTOM", "http://x/v1", "", "", null, false)));
            assertNotNull(AiHouseSettingsRepository.validate(changes("BOGUS", "", "", "", null, false)));
            assertNotNull(AiHouseSettingsRepository.validate(new AiHouseSettingsRepository.Changes(
                true, "25:00", "06:00", "UTC", "NONE", "", "", "", 900, null, false)));
            assertNotNull(AiHouseSettingsRepository.validate(new AiHouseSettingsRepository.Changes(
                true, "22:00", "06:00", "Mars/Base", "NONE", "", "", "", 900, null, false)));
            assertNotNull(AiHouseSettingsRepository.validate(new AiHouseSettingsRepository.Changes(
                true, "22:00", "06:00", "UTC", "NONE", "", "", "", 5, null, false)));
            assertNull(AiHouseSettingsRepository.validate(changes("NONE", "", "", "", null, false)));
            assertThrows(AiConnectionException.class,
                () -> settings.save(changes("CUSTOM", "ftp://x", "qwen", "", null, false), "toby"));
        }
        @Test void windowCrossesMidnightAndCanBeDisabled() {
            var current = settings.current(); // 22:00-06:00 Los Angeles
            assertTrue(AiHouseSettingsRepository.isInWindow(current, at("2026-11-18T23:30:00-08:00")));
            assertTrue(AiHouseSettingsRepository.isInWindow(current, at("2026-11-19T05:59:00-08:00")));
            assertFalse(AiHouseSettingsRepository.isInWindow(current, at("2026-11-19T06:00:00-08:00")));
            assertFalse(AiHouseSettingsRepository.isInWindow(current, at("2026-11-18T12:00:00-08:00")));
            assertTrue(AiHouseSettingsRepository.isInWindow(current, at("2026-11-18T22:00:00-08:00")));
            settings.setClock(Clock.fixed(at("2026-11-18T23:30:00-08:00"), java.time.ZoneOffset.UTC));
            assertTrue(settings.isNightWindowOpen());
            settings.save(new AiHouseSettingsRepository.Changes(false, "22:00", "06:00", "America/Los_Angeles",
                "NONE", "", "", "", 900, null, false), "toby");
            assertFalse(settings.isNightWindowOpen());
        }
        @Test void sameDayWindowWorksToo() {
            settings.save(new AiHouseSettingsRepository.Changes(true, "01:00", "05:00", "UTC",
                "NONE", "", "", "", 900, null, false), "toby");
            assertTrue(AiHouseSettingsRepository.isInWindow(settings.current(), at("2026-11-18T03:00:00Z")));
            assertFalse(AiHouseSettingsRepository.isInWindow(settings.current(), at("2026-11-18T06:00:00Z")));
        }
        private java.time.Instant at(String time) {
            return java.time.OffsetDateTime.parse(time).toInstant();
        }
    }
}
