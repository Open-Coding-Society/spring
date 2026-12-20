package com.open.spring.mvc.aiconnections;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Flow;
import javax.net.ssl.SSLSession;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;

/**
 * An OpenAI-compatible house model server for tests, behind a mocked HttpClient. Requests are named
 * by route: "list" (GET /models), "probe:<model>" (a one-token check) and "chat:<model>" (real work).
 * Each route answers from its own list, in order, and its last answer repeats. An answer can take
 * time on {@link #clock}, so a slow model uses up a waiting user's time limit.
 */
final class FakeHouseServer {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** A status and body, or an exception the request throws, after {@code takes} on the clock. */
    record Answer(int status, String body, Exception thrown, Duration takes) {
        Answer taking(Duration time) {
            return new Answer(status, body, thrown, time);
        }
    }

    final HttpClient http = mock(HttpClient.class);
    final TestClock clock = new TestClock(Instant.parse("2026-03-02T15:00:00Z"));
    private final Map<String, Deque<Answer>> answers = new HashMap<>();
    private final List<String> routes = new ArrayList<>();
    private final List<HttpRequest> requests = new ArrayList<>();

    FakeHouseServer() {
        try {
            when(http.send(any(HttpRequest.class), any())).thenAnswer(call -> answer(call.getArgument(0)));
        } catch (IOException | InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static Answer ok(String body) {
        return new Answer(200, body, null, Duration.ZERO);
    }

    static Answer status(int status, String body) {
        return new Answer(status, body, null, Duration.ZERO);
    }

    static Answer fails(Exception thrown) {
        return new Answer(0, null, thrown, Duration.ZERO);
    }

    /** A chat completion whose message is {@code content}. */
    static String chat(String content) {
        return "{\"choices\":[{\"message\":{\"content\":" + TextNode.valueOf(content)
                + "},\"finish_reason\":\"stop\"}]}";
    }

    /** A model list in the OpenAI shape. */
    static String lists(String... models) {
        return "{\"data\":[" + String.join(",", Arrays.stream(models)
                .map(model -> "{\"id\":" + TextNode.valueOf(model) + "}").toList()) + "]}";
    }

    /** The JSON body a request sends, or "" for a GET. */
    static String published(HttpRequest request) {
        var bytes = new ByteArrayOutputStream();
        request.bodyPublisher().ifPresent(publisher -> publisher.subscribe(new Flow.Subscriber<ByteBuffer>() {
            @Override public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }
            @Override public void onNext(ByteBuffer buffer) {
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                bytes.write(chunk, 0, chunk.length);
            }
            @Override public void onError(Throwable error) {
                throw new AssertionError(error);
            }
            @Override public void onComplete() {
            }
        }));
        return bytes.toString(StandardCharsets.UTF_8);
    }

    /** Sets a route's answers, replacing any it had. */
    synchronized FakeHouseServer on(String route, Answer... given) {
        answers.put(route, new ArrayDeque<>(List.of(given)));
        return this;
    }

    /** Every route asked, in order. */
    synchronized List<String> routes() {
        return List.copyOf(routes);
    }

    synchronized List<HttpRequest> requests(String route) {
        List<HttpRequest> matching = new ArrayList<>();
        for (int i = 0; i < routes.size(); i++) {
            if (routes.get(i).equals(route)) {
                matching.add(requests.get(i));
            }
        }
        return matching;
    }

    synchronized List<HttpRequest> requests() {
        return List.copyOf(requests);
    }

    HttpRequest last(String route) {
        return requests(route).getLast();
    }

    private synchronized HttpResponse<String> answer(HttpRequest request) throws Exception {
        String route = route(request);
        routes.add(route);
        requests.add(request);
        Deque<Answer> queue = answers.get(route);
        if (queue == null || queue.isEmpty()) {
            throw new AssertionError("The fake house server has no answer for " + route);
        }
        Answer answer = queue.size() > 1 ? queue.poll() : queue.peek();
        clock.advance(answer.takes());
        if (answer.thrown() != null) {
            throw answer.thrown();
        }
        return new Response(answer.status(), answer.body(), request);
    }

    private static String route(HttpRequest request) throws IOException {
        if (request.uri().getPath().endsWith("/models")) {
            return "list";
        }
        JsonNode body = MAPPER.readTree(published(request));
        return (body.has("max_tokens") ? "probe:" : "chat:") + body.path("model").asText();
    }

    /** A clock a test or a slow answer moves forward. */
    static final class TestClock extends Clock {
        private Instant now;

        TestClock(Instant start) {
            now = start;
        }

        @Override public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override public synchronized Instant instant() {
            return now;
        }

        synchronized void advance(Duration time) {
            now = now.plus(time);
        }

        synchronized void set(Instant time) {
            now = time;
        }
    }

    private record Response(int statusCode, String body, HttpRequest request) implements HttpResponse<String> {
        @Override public Optional<HttpResponse<String>> previousResponse() {
            return Optional.empty();
        }

        @Override public HttpHeaders headers() {
            return HttpHeaders.of(Map.of(), (name, value) -> true);
        }

        @Override public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override public URI uri() {
            return request.uri();
        }

        @Override public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }
}
