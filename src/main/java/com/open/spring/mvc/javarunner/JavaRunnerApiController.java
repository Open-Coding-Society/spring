package com.open.spring.mvc.javarunner;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import io.github.cdimascio.dotenv.Dotenv;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.util.Map;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/run")
public class JavaRunnerApiController {

    // The runner answers within a few seconds (3s to compile, 3s to run). Without
    // these limits a runner that stops answering holds this request until the proxy
    // in front of Spring gives up.
    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 15000;

    private final LocalJavaRunner localJavaRunner;
    private final RestClient restClient;
    private final boolean isProduction;
    private final boolean allowLocalRunner;
    private final String runnerUrl;

    @Autowired
    public JavaRunnerApiController(RestClient.Builder builder, LocalJavaRunner localJavaRunner) {
        this(builder, localJavaRunner, Dotenv.configure().ignoreIfMissing().load());
    }

    JavaRunnerApiController(RestClient.Builder builder, LocalJavaRunner localJavaRunner, Dotenv dotenv) {
        this(builder, localJavaRunner,
                Boolean.parseBoolean(dotenv.get("IS_PRODUCTION", "false")),
                Boolean.parseBoolean(dotenv.get("ALLOW_LOCAL_JAVA_RUNNER", "false")),
                dotenv.get("JAVA_RUNNER_URL", "http://code_runner:8592"));
    }

    JavaRunnerApiController(RestClient.Builder builder, LocalJavaRunner localJavaRunner,
            boolean isProduction, boolean allowLocalRunner, String runnerUrl) {
        this.restClient = runnerClient(builder, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        this.localJavaRunner = localJavaRunner;
        this.isProduction = isProduction;
        this.allowLocalRunner = allowLocalRunner;
        this.runnerUrl = runnerUrl;
    }

    static RestClient runnerClient(RestClient.Builder builder, int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);

        return builder.requestFactory(factory).build();
    }

    // Spring wraps a read timeout in different exceptions depending on when it happens,
    // so look for it anywhere in the chain.
    static boolean isTimeout(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException) {
                return true;
            }
        }

        return false;
    }

    @PostMapping("/java")
    public ResponseEntity<Map<String, String>> runJava(
            @RequestBody Map<String, String> body,
            HttpServletRequest request) {

        // /run/** needs no login, and the local runner compiles and runs the code as this
        // server's own process, with no sandbox. So it is off unless a developer turns it on
        // with ALLOW_LOCAL_JAVA_RUNNER=true, and even then it only serves a direct request from
        // the same machine. Everything else goes to the sandboxed Docker runner.
        if (isProduction || !allowLocalRunner || !isDirectLocalRequest(request)) {
            return runInDocker(body);
        }

        return runLocally(body);
    }

    static boolean isDirectLocalRequest(HttpServletRequest request) {
        // Spring's forwarded-header support wraps the request, hides the X-Forwarded-*
        // headers and reports the first X-Forwarded-For address as getRemoteAddr(), and a
        // caller can write that header itself. So read the request as the server received it.
        ServletRequest raw = request;
        while (raw instanceof ServletRequestWrapper wrapper) {
            raw = wrapper.getRequest();
        }
        if (!(raw instanceof HttpServletRequest received)) {
            return false;
        }

        if (received.getHeader("X-Forwarded-For") != null
                || received.getHeader("Forwarded") != null
                || received.getHeader("X-Real-IP") != null) {
            return false;
        }

        String remote = received.getRemoteAddr();
        if (remote == null) {
            return false;
        }

        try {
            // An IP literal is parsed here, never looked up.
            return InetAddress.getByName(remote).isLoopbackAddress();
        } catch (Exception e) {
            return false;
        }
    }

    private ResponseEntity<Map<String, String>> runInDocker(
            Map<String, String> body) {

        try {
            Map<String, String> response =
                    restClient.post()
                            .uri(runnerUrl + "/java")
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(body)
                            .retrieve()
                            .body(new ParameterizedTypeReference<>() {});

            return ResponseEntity.ok(response);

        } catch (Exception e) {
            if (isTimeout(e)) {
                return ResponseEntity
                        .status(HttpStatus.GATEWAY_TIMEOUT)
                        .body(Map.of(
                                "output",
                                "The Java runner took too long to answer. Please try again."
                        ));
            }

            return ResponseEntity
                    .status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of(
                            "output",
                            "Could not connect to Java runner: "
                                    + e.getMessage()
                    ));
        }
    }

    private ResponseEntity<Map<String, String>> runLocally(
            Map<String, String> body) {

        try {
            String output = localJavaRunner.run(body);

            return ResponseEntity.ok(Map.of(
                    "output",
                    output
            ));

        } catch (Exception e) {
            return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of(
                            "output",
                            "Could not run Java locally: "
                                    + e.getMessage()
                    ));
        }
    }
}
