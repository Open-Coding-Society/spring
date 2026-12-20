package com.open.spring.mvc.aiconnections;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.person.Person;
import com.sun.net.httpserver.HttpServer;

/** A single offline provider behind the real router, so tests exercise per-attempt validation. */
public final class AiTestProvider {
    public final AiConnectionService connections = mock(AiConnectionService.class);
    public final AiProviderClient client = mock(AiProviderClient.class);
    public final AiGradingRouter router = new AiGradingRouter(connections, client, "test-key", "");

    public AiTestProvider() {
        when(client.isConfigured(AiProvider.gemini)).thenReturn(true);
    }

    public static AiConnectionService signedIn(long id) {
        var connections = mock(AiConnectionService.class);
        var person = mock(Person.class);
        when(person.getId()).thenReturn(id);
        when(connections.currentRequester()).thenReturn(person);
        return connections;
    }

    /**
     * A house client for a fake server whose chat endpoint is {prefix}/chat/completions. The client reads
     * the server's model list first, so this serves {prefix}/models listing one model.
     */
    public static AiHouseModelClient house(HttpServer server, String prefix) {
        server.createContext(prefix + "/models", exchange -> {
            try (exchange) {
                byte[] body = "{\"data\":[{\"id\":\"qwen\"}]}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        var settings = mock(AiHouseSettingsRepository.class);
        when(settings.current()).thenReturn(new AiHouseSettingsRepository.HouseSettings(false, "22:00", "06:00",
                "UTC", AiHouseSettingsRepository.Preset.CUSTOM,
                "http://127.0.0.1:" + server.getAddress().getPort() + prefix, 30, false, Map.of(), null, null));
        return new AiHouseModelClient(settings, new ObjectMapper());
    }

    public void reply(String answer) {
        doReturn(answer).when(client).generate(any(), any(), any());
    }

    public void fail(RuntimeException failure) {
        doThrow(failure).when(client).generate(any(), any(), any());
    }

    public AiPrompt prompt() {
        var prompt = ArgumentCaptor.forClass(AiPrompt.class);
        verify(client, atLeastOnce()).generate(any(), any(), prompt.capture());
        return prompt.getValue();
    }
}
