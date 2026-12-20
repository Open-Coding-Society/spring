package com.open.spring.mvc.javarunner;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;
import org.springframework.web.filter.ForwardedHeaderFilter;

/**
 * POST /run/java needs no login. When IS_PRODUCTION is not set, the code used to be compiled
 * and run by the Spring process itself for every caller, so anyone who could reach the server
 * could run commands on it. The local runner must only serve a developer on the same machine;
 * everything else goes to the sandboxed Docker runner.
 */
class JavaRunnerLocalOnlyTest {

    private static final String CODE = "{\"code\":\"public class Main { public static void main(String[] a) {} }\"}";

    private LocalJavaRunner localRunner;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        localRunner = mock(LocalJavaRunner.class);
        when(localRunner.run(any())).thenReturn("ran locally");
        mvc = mvcFor(true);
    }

    private MockMvc mvcFor(boolean allowLocalRunner) {
        // The Docker runner URL points nowhere, so only a local run can answer "ran locally".
        JavaRunnerApiController controller = new JavaRunnerApiController(
                RestClient.builder(), localRunner, false, allowLocalRunner, "http://127.0.0.1:9");
        // Covers the framework strategy too: this filter rewrites the remote address from the headers.
        return MockMvcBuilders.standaloneSetup(controller).addFilters(new ForwardedHeaderFilter()).build();
    }

    @Test
    void theLocalRunnerIsOffUnlessADeveloperTurnsItOn() throws Exception {
        MockMvc defaults = mvcFor(false);
        defaults.perform(run("127.0.0.1"));
        defaults.perform(run("172.18.0.5").header("X-Forwarded-For", "127.0.0.1"));
        verify(localRunner, never()).run(any());
    }

    private MockHttpServletRequestBuilder run(String remoteAddr) {
        return post("/run/java").contentType(MediaType.APPLICATION_JSON).content(CODE)
                .with(r -> { r.setRemoteAddr(remoteAddr); return r; });
    }

    @Test
    void aDeveloperOnTheSameMachineStillRunsLocally() throws Exception {
        mvc.perform(run("127.0.0.1")).andExpect(jsonPath("$.output").value("ran locally"));
        verify(localRunner).run(any());
    }

    @Test
    void aRemoteCallerNeverReachesTheLocalRunner() throws Exception {
        mvc.perform(run("203.0.113.7"));
        verify(localRunner, never()).run(any());
    }

    @Test
    void aRequestThroughNginxNeverReachesTheLocalRunner() throws Exception {
        // Docker publishes the port through its bridge, so nginx connects from the gateway.
        mvc.perform(run("172.17.0.1").header("X-Forwarded-For", "203.0.113.7").header("X-Real-IP", "203.0.113.7"));
        mvc.perform(run("127.0.0.1").header("X-Forwarded-For", "203.0.113.7").header("X-Real-IP", "203.0.113.7"));
        verify(localRunner, never()).run(any());
    }

    @Test
    void aForgedForwardedForSayingLoopbackDoesNotCount() throws Exception {
        // nginx appends the real address, so the caller's own value comes first, and the
        // forwarded-header filter reports that first value as the remote address.
        mvc.perform(run("172.17.0.1").header("X-Forwarded-For", "127.0.0.1, 203.0.113.7"));
        mvc.perform(run("172.17.0.1").header("Forwarded", "for=127.0.0.1"));
        verify(localRunner, never()).run(any());
    }
}
