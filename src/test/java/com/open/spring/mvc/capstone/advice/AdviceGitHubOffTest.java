package com.open.spring.mvc.capstone.advice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.open.spring.mvc.calls.CallTestStore;

/** With calls.github.enabled off, a refresh asks GitHub nothing and says so; the receipts already linked stay readable. */
class AdviceGitHubOffTest {

    private final AdviceFixture advice = new AdviceFixture();

    @AfterEach
    void tearDown() {
        advice.close();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String uid, String body) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return advice.mvc.perform(request.principal(CallTestStore.login(advice.calls.people.findByUid(uid)))
                .header("Origin", "http://localhost:4500").header("X-Origin", "client"));
    }

    @Test
    void aRefreshIsGitHubOffAndNothingIsAsked() throws Exception {
        send(put("/api/advice/repo"), "callstudent1", "{\"groupId\":12,\"repo\":\"Open-Coding-Society/pages\"}")
                .andExpect(status().isOk());
        advice.gitHubProperties.setEnabled(false);

        send(post("/api/advice/refresh"), "callstudent1", "{\"groupId\":12}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.reason").value("GITHUB_OFF"));
        send(get("/api/advice").param("groupId", "12"), "callstudent1", null).andExpect(status().isOk());
        assertEquals(0, advice.gitHub.asked.size());
    }
}
