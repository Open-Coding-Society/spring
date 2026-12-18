package com.open.spring.mvc.calls.code;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.function.IntFunction;

import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.video.InCallTestCall;
import com.open.spring.mvc.github.GitHubApi;
import com.open.spring.mvc.github.GitHubBudget;
import com.open.spring.mvc.github.GitHubCache;
import com.open.spring.mvc.github.GitHubExceptionHandler;
import com.open.spring.mvc.github.GitHubProperties;
import com.open.spring.mvc.github.GitHubReader;
import com.open.spring.mvc.github.GitHubStub;
import com.open.spring.mvc.person.Person;

/**
 * The in-call tools' test call (group 12, a teacher, a mentor, two students and a stranger) with a stand-in GitHub
 * on this machine behind the real GitHubReader, and Code together's controllers over both, answered by the calls
 * and GitHub exception handlers as Spring wires them. The stand-in holds ocs-demo/comm-and-cap's main at SHA.
 */
final class CodeTogetherCall implements AutoCloseable {

    static final String SHA = "4f1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e6f7a8b9c";
    static final String REPO = "/repos/ocs-demo/comm-and-cap";

    final InCallTestCall call;
    final GitHubStub gitHub = new GitHubStub();
    final GitHubProperties gitHubProperties = new GitHubProperties();
    final CallGitHubShareSettings shareSettings = new CallGitHubShareSettings();
    final CallWalkSettings walkSettings = new CallWalkSettings();
    final ObjectMapper json = new ObjectMapper();
    GitHubReader reader;
    CallGitHubShares shares;
    CallCodeLinks links;
    CallPullReads pulls;
    CallWalks walks;
    private MockMvc mvc;

    private CodeTogetherCall(InCallTestCall call, String token) {
        this.call = call;
        GitHubApi api = new GitHubApi(gitHub.baseUrl(), token);
        reader = new GitHubReader(gitHubProperties, api, new GitHubBudget(gitHubProperties, api.hasToken(), call.store.scheduler.clock),
                new GitHubCache(gitHubProperties, call.store.scheduler.clock), call.store.scheduler.clock);
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("gitHubReader", reader);
        shares = new CallGitHubShares(call.seats, call.store.limits, shareSettings, beans.getBeanProvider(GitHubReader.class));
        links = new CallCodeLinks(shares, shareSettings);
        pulls = new CallPullReads(shares, shareSettings);
        walks = new CallWalks(call.seats, call.store.directory, pulls, shares, call.store.limits, walkSettings);
        call.store.with(new CallWalkSections(walks));
        mvc = MockMvcBuilders.standaloneSetup(new GitHubFileController(call.calls(), links),
                new GitHubPullController(call.calls(), pulls), new CallWalkController(call.calls(), walks))
                .setControllerAdvice(call.store.exceptionHandler(), new GitHubExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
    }

    /** On Galène or the mesh; token is the school's GitHub token ("" for none: GitHub then hides private repos itself). */
    static CodeTogetherCall on(InCallTestCall call, String token) {
        return new CodeTogetherCall(call, token);
    }

    long id() {
        return call.id();
    }

    ResultActions get(String path, Person person) throws Exception {
        return send(MockMvcRequestBuilders.get(path), person);
    }

    ResultActions send(MockHttpServletRequestBuilder request, Person person) throws Exception {
        return mvc.perform(request.principal(CallTestStore.login(person)).header("Origin", InCallTestCall.ORIGIN)
                .header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON));
    }

    /** A file at ref SHA on the stand-in, made of these lines, as GitHub's contents API answers it. */
    void file(String path, int lines, IntFunction<String> line) {
        StringBuilder text = new StringBuilder();
        for (int n = 1; n <= lines; n++) {
            text.append(line.apply(n)).append('\n');
        }
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        Map<String, Object> answer = Map.of("type", "file", "encoding", "base64", "size", bytes.length,
                "name", path.substring(path.lastIndexOf('/') + 1), "path", path, "sha", "1".repeat(40),
                "content", Base64.getMimeEncoder().encodeToString(bytes));
        try {
            byte[] body = json.writeValueAsBytes(answer);
            gitHub.answer(REPO + "/contents/" + path + "?ref=" + SHA, request -> new GitHubStub.Answer(200, Map.of(), body, false));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** main is at SHA, and pull request 7 (three files, checks build and test, test failing) is open. */
    CodeTogetherCall withMainAndPull7() {
        gitHub.answer(REPO + "/commits/main", 200, "commit.json");
        gitHub.answer(REPO + "/pulls/7", 200, "pull.json");
        gitHub.answer(REPO + "/pulls/7/files?per_page=" + Math.min(100, shareSettings.getPrMaxFiles()), 200, "pull-files.json");
        gitHub.answer(REPO + "/commits/" + SHA + "/check-runs?per_page=100", 200, "check-runs.json");
        return this;
    }

    @Override
    public void close() {
        gitHub.close();
    }
}
