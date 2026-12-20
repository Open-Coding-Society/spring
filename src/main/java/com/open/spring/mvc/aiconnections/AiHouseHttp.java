package com.open.spring.mvc.aiconnections;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * One request to the house model server over its OpenAI-compatible API (OCS Intelligence's LiteLLM
 * gateway, Ollama, vLLM or llama.cpp). An error that says something about the server or a model
 * becomes an {@link AiHouseFailure}; any other is an ordinary {@link AiProviderFailure}. Deciding
 * which models to ask, and when the server is down, is {@link AiHouseModelClient}'s job. Failures
 * carry Spring's own messages, never a provider body or key.
 */
final class AiHouseHttp {
    private final ObjectMapper mapper;
    private final HttpClient http;

    AiHouseHttp(ObjectMapper mapper, HttpClient http) {
        this.mapper = mapper;
        this.http = http;
    }

    static HttpClient defaultClient() {
        // Redirects are not followed (the default), so an admin-entered URL can't bounce elsewhere.
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    /**
     * The models {@code GET {baseUrl}/models} offers this key, in the server's order, without
     * duplicates. OpenAI-compatible servers answer {"data":[{"id":…}]}; Ollama's own list is
     * {"models":[{"name":…}]}.
     */
    List<String> listModels(String baseUrl, String key, Duration timeout) {
        JsonNode body = send(baseUrl + "/models", key, null, timeout);
        List<String> models = new ArrayList<>();
        body.path("data").forEach(model -> addModel(models, model.path("id").asText("")));
        body.path("models").forEach(model -> addModel(models, model.path("name").asText(model.path("model").asText(""))));
        return models;
    }

    /**
     * Asks a model for one token. Only whether it answered matters: one token stops at the length
     * limit and may hold nothing but the start of a think block, so the text is never read.
     */
    void probe(String baseUrl, String key, String model, Duration timeout) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(Map.of("role", "user", "content", "Reply with OK.")));
        body.put("max_tokens", 1);
        body.put("temperature", 0);
        body.put("stream", false);
        send(baseUrl + "/chat/completions", key, body, timeout);
    }

    /** Sends a GET (no body) or a JSON POST and returns the JSON object answered. */
    JsonNode send(String url, String key, Map<String, Object> body, Duration timeout) {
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
            if (status < 200 || status >= 300) {
                AiProviderFailure ordinary = AiProviderFailure.httpError(mapper, status, response.body(), false);
                AiHouseFailure house = AiHouseFailure.fromStatus(status, response.body());
                // For the statuses fromStatus reads, httpError's answer is final only for a content-policy
                // refusal (a rejected 400 is a RejectedRequest). A refusal is the prompt's whatever the
                // status, so no other model or provider is asked.
                boolean refused = !ordinary.isOperational() && !(ordinary instanceof AiProviderFailure.RejectedRequest);
                throw house != null && !refused ? house : ordinary;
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
            throw AiHouseFailure.unreachable();
        } catch (HttpTimeoutException e) {
            throw AiHouseFailure.timedOut();
        } catch (JsonProcessingException e) {
            throw new AiProviderFailure.InvalidAnswer("The house model returned an invalid response.");
        } catch (IOException e) {
            if (e.getCause() instanceof ConnectException) {
                throw AiHouseFailure.unreachable();
            }
            throw new AiProviderFailure(true, "The house model connection dropped.");
        } catch (IllegalArgumentException e) {
            throw new AiProviderFailure(true, "The house model configuration or credential is invalid.");
        }
    }

    static String trimSlash(String url) {
        String value = url.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static void addModel(List<String> models, String id) {
        if (!id.isBlank() && !models.contains(id)) {
            models.add(id);
        }
    }
}
