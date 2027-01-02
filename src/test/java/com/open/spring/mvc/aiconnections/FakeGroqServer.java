package com.open.spring.mvc.aiconnections;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Stands in for Groq on localhost and keeps its free plan's minute: a request asks for its prompt plus
 * max_completion_tokens, and it gets 413 when that is more than a minute holds and 429 when it is more
 * than the minute has left. Afterwards only what was really used counts. {@link #next} answers once in
 * another way. Its minute runs on the test's clock.
 */
public final class FakeGroqServer implements AutoCloseable {
    static final int TOKENS_A_MINUTE = 8_000;

    private record Used(Instant at, int tokens) {}
    private record Reply(int status, String body) {}

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpServer server;
    private final Clock clock;
    private final Deque<Used> minute = new ArrayDeque<>();
    private final Deque<Reply> replies = new ArrayDeque<>();
    private final CountDownLatch closed = new CountDownLatch(1);
    public final List<JsonNode> asked = new ArrayList<>();
    public final List<Integer> statuses = new ArrayList<>();
    public String answer = "{\"title\":\"Flood Watch\",\"sections\":[]}";
    /** What the model thinks and writes for each answer. */
    public int answerTokens = 1_700;
    public boolean hangs;
    /** How much later than it was sent the next request arrives. */
    public Duration onTheWay = Duration.ZERO;

    public FakeGroqServer(Clock clock) throws IOException {
        this.clock = clock;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "fake-groq");
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/openai/v1/chat/completions", this::chat);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/openai/v1/chat/completions";
    }

    public synchronized void next(int status, String body) {
        replies.add(new Reply(status, body));
    }

    private void chat(HttpExchange exchange) throws IOException {
        JsonNode body = mapper.readTree(exchange.getRequestBody());
        if (hangs) {
            try {
                closed.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Reply reply = answer(body);
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        try (exchange) {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
        } catch (IOException gone) {
            // A client that stopped waiting is not there to read this.
        }
    }

    private synchronized Reply answer(JsonNode body) {
        asked.add(body);
        Reply reply = replies.isEmpty() ? count(body) : replies.poll();
        statuses.add(reply.status());
        return reply;
    }

    private Reply count(JsonNode body) {
        Instant now = clock.instant().plus(onTheWay);
        minute.removeIf(used -> !used.at().plus(Duration.ofMinutes(1)).isAfter(now));
        int prompt = 0;
        for (JsonNode message : body.path("messages")) prompt += message.path("content").asText().length() / 4;
        int wanted = prompt + body.path("max_completion_tokens").asInt();
        if (wanted > TOKENS_A_MINUTE) {
            return new Reply(413, "{\"error\":{\"message\":\"Request too large for model on tokens per minute (TPM)\",\"type\":\"tokens\",\"code\":\"rate_limit_exceeded\"}}");
        }
        if (minute.stream().mapToInt(Used::tokens).sum() + wanted > TOKENS_A_MINUTE) {
            return new Reply(429, "{\"error\":{\"message\":\"Rate limit reached for model\",\"type\":\"tokens\",\"code\":\"rate_limit_exceeded\"}}");
        }
        minute.add(new Used(now, prompt + answerTokens));
        return new Reply(200, "{\"choices\":[{\"message\":{\"content\":" + TextNode.valueOf(answer)
                + "},\"finish_reason\":\"stop\"}],\"usage\":{\"total_tokens\":" + (prompt + answerTokens) + "}}");
    }

    @Override public void close() {
        closed.countDown();
        server.stop(0);
    }
}
