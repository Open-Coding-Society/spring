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
 * the test set, anything else is GitHub's 404, and every request is kept with its headers.
 */
final class GitHubStub implements AutoCloseable {

    /** One request as it arrived: the method, the path with its query, and the headers (any case). */
    record Asked(String method, String target, Map<String, List<String>> headers) {
        String header(String name) {
            List<String> values = headers.get(name);
            return values == null || values.isEmpty() ? null : values.get(0);
        }
    }

    /** What a route sends back. A length of -1 sends the body chunked, without Content-Length. */
    record Answer(int status, Map<String, String> headers, byte[] body, boolean chunked) {}

    final List<Asked> asked = new CopyOnWriteArrayList<>();
    private final Map<String, Function<Asked, Answer>> routes = new ConcurrentHashMap<>();
    private final HttpServer server;

    GitHubStub() {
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
            Function<Asked, Answer> route = routes.get(target);
            Answer answer = route == null
                    ? new Answer(404, Map.of(), "{\"message\":\"Not Found\",\"status\":\"404\"}".getBytes(StandardCharsets.UTF_8), false)
                    : route.apply(request);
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

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** This route answers with a fixture from src/test/resources/github/answers and these headers. */
    void answer(String target, int status, String fixture, String... headerPairs) {
        byte[] body = fixture == null ? new byte[0] : fixture(fixture);
        Map<String, String> headers = pairs(headerPairs);
        routes.put(target, request -> new Answer(status, headers, body, false));
    }

    /** This route answers however the function says. */
    void answer(String target, Function<Asked, Answer> answer) {
        routes.put(target, answer);
    }

    static Map<String, String> pairs(String... headerPairs) {
        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i + 1 < headerPairs.length; i += 2) {
            headers.put(headerPairs[i], headerPairs[i + 1]);
        }
        return headers;
    }

    static byte[] fixture(String name) {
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
    long count(String target) {
        return asked.stream().filter(request -> request.target().equals(target)).count();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
