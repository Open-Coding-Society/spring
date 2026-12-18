package com.open.spring.mvc.github;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.sun.net.httpserver.HttpServer;

/**
 * GitHub's API as a test wants it, on this machine: each route (path and query, exactly as asked) answers what
 * the test set, anything else goes to the fallback (GitHub's 404 unless a test sets one), and every request is
 * kept with its headers. Public so other packages' tests (advice receipts) put the real reader in front of it.
 */
public final class GitHubStub implements AutoCloseable {

    /** One request as it arrived: the method, the path with its query, and the headers (any case). */
    public record Asked(String method, String target, Map<String, List<String>> headers) {
        public String header(String name) {
            List<String> values = headers.get(name);
            return values == null || values.isEmpty() ? null : values.get(0);
        }
    }

    /** What a route sends back. A length of -1 sends the body chunked, without Content-Length. */
    public record Answer(int status, Map<String, String> headers, byte[] body, boolean chunked) {
        /** GitHub's 404, as it answers a path it doesn't have. */
        public static Answer notFound() {
            return new Answer(404, Map.of(), "{\"message\":\"Not Found\",\"status\":\"404\"}".getBytes(StandardCharsets.UTF_8), false);
        }
    }

    public final List<Asked> asked = new CopyOnWriteArrayList<>();
    private final Map<String, Function<Asked, Answer>> routes = new ConcurrentHashMap<>();
    private volatile Function<Asked, Answer> fallback = request -> Answer.notFound();
    private final HttpServer server;

    public GitHubStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            String target = exchange.getRequestURI().getRawPath() + (query == null ? "" : "?" + query);
            Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            exchange.getRequestHeaders().forEach(headers::put);
            Asked request = new Asked(exchange.getRequestMethod(), target, headers);
            asked.add(request);
            Answer answer = routes.getOrDefault(target, fallback).apply(request);
            answer.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
            exchange.getResponseHeaders().putIfAbsent("Content-Type", List.of("application/json; charset=utf-8"));
            byte[] body = answer.body() == null ? new byte[0] : answer.body();
            long length = answer.chunked() ? 0 : (body.length == 0 ? -1 : body.length);
            exchange.sendResponseHeaders(answer.status(), length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
            exchange.close();
        });
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** This route answers with a fixture from src/test/resources/github/answers and these headers. */
    public void answer(String target, int status, String fixture, String... headerPairs) {
        byte[] body = fixture == null ? new byte[0] : fixture(fixture);
        Map<String, String> headers = pairs(headerPairs);
        routes.put(target, request -> new Answer(status, headers, body, false));
    }

    /** This route answers however the function says. */
    public void answer(String target, Function<Asked, Answer> answer) {
        routes.put(target, answer);
    }

    /** Every target no route names answers however the function says. */
    public void fallback(Function<Asked, Answer> answer) {
        fallback = answer;
    }

    public static Map<String, String> pairs(String... headerPairs) {
        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i + 1 < headerPairs.length; i += 2) {
            headers.put(headerPairs[i], headerPairs[i + 1]);
        }
        return headers;
    }

    public static byte[] fixture(String name) {
        try (InputStream in = GitHubStub.class.getResourceAsStream("/github/answers/" + name)) {
            if (in == null) {
                throw new IllegalArgumentException("no fixture " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** How many requests asked for this target. */
    public long count(String target) {
        return asked.stream().filter(request -> request.target().equals(target)).count();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
