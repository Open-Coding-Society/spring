package com.open.spring.mvc.person;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.open.spring.mvc.person.Email.ResetCode;

/**
 * POST /mvc/person/reset/start on a server with no RESET_TOKEN_SECRET: ResetCode fails closed on
 * purpose, and the route says so with a 503 and a plain message instead of a bare 500.
 * FAKE TEST DATA: the account and email are made up.
 */
class ResetNotConfiguredTest {

    private static final String UID = "fake-test-student";

    private MockMvc controllerFor(PersonDetailsService details) {
        PersonViewController controller = new PersonViewController();
        ReflectionTestUtils.setField(controller, "repository", details);
        ReflectionTestUtils.setField(controller, "defaultPassword", "Fake-test-pass1!");
        return MockMvcBuilders.standaloneSetup(controller).build();
    }

    private PersonDetailsService knownStudent() {
        PersonDetailsService details = mock(PersonDetailsService.class);
        Person person = new Person();
        person.setUid(UID);
        person.setEmail("fake-test-student@example.test");
        when(details.getByUid(UID)).thenReturn(person);
        return details;
    }

    @Test
    void aMissingResetSecretAnswers503WithAPlainMessage() throws Exception {
        try (MockedStatic<ResetCode> reset = mockStatic(ResetCode.class)) {
            reset.when(() -> ResetCode.canIssueResetCode(UID)).thenReturn(true);
            reset.when(() -> ResetCode.GenerateResetCode(UID))
                    .thenThrow(new ResetCode.NotConfigured("RESET_TOKEN_SECRET is not set."));

            controllerFor(knownStudent())
                    .perform(post("/mvc/person/reset/start").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"uid\":\"" + UID + "\"}"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.error").value(
                            "Password reset is not set up on this server. Tell an admin to set RESET_TOKEN_SECRET."));
        }
    }

    @Test
    void theNotConfiguredErrorIsStillAnIllegalStateException() {
        assertTrue(IllegalStateException.class.isAssignableFrom(ResetCode.NotConfigured.class));
        assertFalse(new ResetCode.NotConfigured("x").getMessage().isBlank());
    }
}
