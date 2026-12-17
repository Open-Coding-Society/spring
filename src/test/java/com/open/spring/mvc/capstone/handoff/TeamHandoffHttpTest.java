package com.open.spring.mvc.capstone.handoff;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.capstone.andon.CapstoneTestTeams;
import com.open.spring.mvc.groups.GroupChatIdentityService.AuthenticatedIdentity;
import com.open.spring.mvc.groups.MessagesStorageUnavailableException;

/**
 * A team's handoff over HTTP, on Galène and on the mesh: the team's students (or staff) write it and the team chat
 * gets a [[handoff]] line, the team's mentors and teachers read it, a teacher links it to the team that takes the
 * project on, which then reads it as "From the last team", and a reflection goes into the team chat as text.
 */
class TeamHandoffHttpTest {

    private static final String NOTES = "{\"works\":\"Login and the board\",\"next\":\"Deploy the calendar\","
            + "\"gotchas\":\"The test server sleeps\",\"links\":[\"https://github.com/ocs/comm\"]}";

    private CapstoneTestTeams school;
    private MockMvc mvc;

    static Stream<CallTestStore> transports() {
        return Stream.of(new CallTestStore(), CallTestStore.mesh());
    }

    private void open(CallTestStore store) {
        school = new CapstoneTestTeams(store);
        new TeamHandoffTableInitializer(school.jdbc, store.properties).initialize();
        TeamHandoffService handoffs = new TeamHandoffService(new TeamHandoffRepository(school.jdbc), school.teams,
                store.groupChats, store.scheduler.clock);
        mvc = school.mvc(new TeamHandoffApiRestController(store.controller(), handoffs));
    }

    @AfterEach
    void close() {
        school.close();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String uid) throws Exception {
        return CapstoneTestTeams.send(mvc, school, request, uid);
    }

    private ResultActions save(String uid, long groupId, String body) throws Exception {
        return send(put("/api/capstone/handoff/" + groupId).contentType(MediaType.APPLICATION_JSON).content(body), uid);
    }

    private ResultActions read(String uid, long groupId) throws Exception {
        return send(get("/api/capstone/handoff/" + groupId), uid);
    }

    private ResultActions inherit(String uid, long groupId, String body) throws Exception {
        return send(post("/api/capstone/handoff/" + groupId + "/inherit").contentType(MediaType.APPLICATION_JSON).content(body), uid);
    }

    private ResultActions reflect(String uid, long groupId, String body) throws Exception {
        return send(post("/api/capstone/handoff/" + groupId + "/reflection").contentType(MediaType.APPLICATION_JSON).content(body), uid);
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aStudentOnTheTeamSavesTheHandoffAndTheTeamChatGetsALine(CallTestStore store) throws Exception {
        open(store);

        save("ada", CapstoneTestTeams.COMM, NOTES)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recorded").value(true))
                .andExpect(jsonPath("$.handoff.works").value("Login and the board"))
                .andExpect(jsonPath("$.handoff.next").value("Deploy the calendar"))
                .andExpect(jsonPath("$.handoff.gotchas").value("The test server sleeps"))
                .andExpect(jsonPath("$.handoff.links[0]").value("https://github.com/ocs/comm"))
                .andExpect(jsonPath("$.handoff.updatedBy").value("ada"))
                .andExpect(jsonPath("$.handoff.inheritedBy").value(nullValue()));

        verify(store.groupChats).publishRecord(eq(CapstoneTestTeams.COMM), eq("[[handoff]]"),
                argThat((AuthenticatedIdentity author) -> "ada".equals(author.getUid())));
        read("niko", CapstoneTestTeams.COMM)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canEdit").value(true))
                .andExpect(jsonPath("$.handoff.works").value("Login and the board"));
    }

    @Test
    void beforeAnySaveTheTeamReadsNoHandoff() throws Exception {
        open(new CallTestStore());

        read("ada", CapstoneTestTeams.COMM)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.team").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.handoff").value(nullValue()))
                .andExpect(jsonPath("$.fromLastTeam", hasSize(0)));
    }

    @ParameterizedTest
    @MethodSource("transports")
    void theTeamsMentorReadsItButNeverWritesIt(CallTestStore store) throws Exception {
        open(store);
        save("ada", CapstoneTestTeams.COMM, NOTES);

        read("callmentor", CapstoneTestTeams.COMM)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canEdit").value(false))
                .andExpect(jsonPath("$.handoff.works").value("Login and the board"));
        save("callmentor", CapstoneTestTeams.COMM, NOTES)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_ON_TEAM"));
        reflect("callmentor", CapstoneTestTeams.COMM, "{\"text\":\"from the mentor\"}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_ON_TEAM"));
    }

    @Test
    void someoneOffTheTeamCannotReadItAndATeacherCanEditAndLink() throws Exception {
        open(new CallTestStore());
        save("ada", CapstoneTestTeams.COMM, NOTES);

        read("stranger", CapstoneTestTeams.COMM)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_ON_TEAM"));
        read("rory", CapstoneTestTeams.COMM).andExpect(status().isForbidden());
        read("avery", CapstoneTestTeams.COMM)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canEdit").value(true))
                .andExpect(jsonPath("$.canLink").value(true));
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aTeacherLinksItToTheNextTeamWhichReadsItFromTheLastTeam(CallTestStore store) throws Exception {
        open(store);
        save("ada", CapstoneTestTeams.COMM, NOTES);

        inherit("avery", CapstoneTestTeams.COMM, "{\"toGroupId\":13}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handoff.inheritedBy.groupId").value(13))
                .andExpect(jsonPath("$.handoff.inheritedBy.team").value("Jarvis3000"));

        read("rory", CapstoneTestTeams.JARVIS)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.handoff").value(nullValue()))
                .andExpect(jsonPath("$.fromLastTeam", hasSize(1)))
                .andExpect(jsonPath("$.fromLastTeam[0].team").value("OCS Comm and Cap"))
                .andExpect(jsonPath("$.fromLastTeam[0].works").value("Login and the board"));
        read("rory", CapstoneTestTeams.COMM)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canEdit").value(false))
                .andExpect(jsonPath("$.fromLastTeam", hasSize(0)));
        save("rory", CapstoneTestTeams.COMM, NOTES).andExpect(status().isForbidden());

        inherit("avery", CapstoneTestTeams.COMM, "{\"toGroupId\":null}")
                .andExpect(jsonPath("$.handoff.inheritedBy").value(nullValue()));
        read("rory", CapstoneTestTeams.JARVIS).andExpect(jsonPath("$.fromLastTeam", hasSize(0)));
    }

    @Test
    void onlyStaffLinkAHandoff() throws Exception {
        open(new CallTestStore());
        save("ada", CapstoneTestTeams.COMM, NOTES);

        inherit("ada", CapstoneTestTeams.COMM, "{\"toGroupId\":13}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_STAFF"));
        inherit("callmentor", CapstoneTestTeams.COMM, "{\"toGroupId\":13}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_STAFF"));
    }

    @Test
    void aLinkNeedsASavedHandoffAndAnotherTeam() throws Exception {
        open(new CallTestStore());

        inherit("avery", CapstoneTestTeams.COMM, "{\"toGroupId\":13}")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("NO_HANDOFF"));
        save("ada", CapstoneTestTeams.COMM, NOTES);
        inherit("avery", CapstoneTestTeams.COMM, "{\"toGroupId\":30}")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("TEAM_NOT_FOUND"));
        inherit("avery", CapstoneTestTeams.COMM, "{\"toGroupId\":12}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("SAME_TEAM"));
        save("ada", CapstoneTestTeams.NOT_A_TEAM, NOTES)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("TEAM_NOT_FOUND"));
    }

    @Test
    void theNotesHaveLimitsAndLinksAreWebAddresses() throws Exception {
        open(new CallTestStore());

        save("ada", CapstoneTestTeams.COMM, "{\"works\":\"" + "x".repeat(2001) + "\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("HANDOFF_TOO_LONG"));
        save("ada", CapstoneTestTeams.COMM, "{\"links\":[" + "\"https://a.example/\",".repeat(10) + "\"https://b.example/\"]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("TOO_MANY_LINKS"));
        save("ada", CapstoneTestTeams.COMM, "{\"links\":[\"javascript:alert(1)\"]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("INVALID_LINK"));
        save("ada", CapstoneTestTeams.COMM, "{\"links\":[\"ftp://files.example/\"]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("INVALID_LINK"));
        save("ada", CapstoneTestTeams.COMM, "{\"links\":[\"  https://ok.example/path  \", \"\"]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.handoff.links", hasSize(1)))
                .andExpect(jsonPath("$.handoff.links[0]").value("https://ok.example/path"));
    }

    @Test
    void aSecondSaveWithinHalfAnHourAddsNoSecondLine() throws Exception {
        open(new CallTestStore());

        save("ada", CapstoneTestTeams.COMM, NOTES).andExpect(jsonPath("$.recorded").value(true));
        school.store.scheduler.clock.advance(Duration.ofMinutes(10));
        save("niko", CapstoneTestTeams.COMM, NOTES.replace("Login", "Sign-in")).andExpect(jsonPath("$.recorded").value(false));
        school.store.scheduler.clock.advance(Duration.ofMinutes(31));
        save("niko", CapstoneTestTeams.COMM, NOTES).andExpect(jsonPath("$.recorded").value(true));

        verify(school.store.groupChats, times(2)).publishRecord(eq(CapstoneTestTeams.COMM), eq("[[handoff]]"), any());
    }

    @Test
    void aChatThatCannotSaveStillKeepsTheHandoff() throws Exception {
        open(new CallTestStore());
        when(school.store.groupChats.publishRecord(anyLong(), anyString(), any()))
                .thenThrow(new MessagesStorageUnavailableException(new RuntimeException("S3 is down")));

        save("ada", CapstoneTestTeams.COMM, NOTES).andExpect(status().isOk()).andExpect(jsonPath("$.recorded").value(false));
        read("ada", CapstoneTestTeams.COMM).andExpect(jsonPath("$.handoff.works").value("Login and the board"));
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aReflectionGoesIntoTheTeamChatAsText(CallTestStore store) throws Exception {
        open(store);

        reflect("ada", CapstoneTestTeams.COMM, "{\"text\":\"  <b>We</b> shipped & learned\\nline two  \"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recorded").value(true));

        verify(store.groupChats).publishRecord(eq(CapstoneTestTeams.COMM),
                eq("[[reflection]] &lt;b&gt;We&lt;/b&gt; shipped &amp; learned<br>line two"),
                argThat((AuthenticatedIdentity author) -> "ada".equals(author.getUid())));
    }

    @Test
    void aReflectionNeedsWordsAndAChatThatSaves() throws Exception {
        open(new CallTestStore());

        reflect("ada", CapstoneTestTeams.COMM, "{\"text\":\"   \"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("EMPTY_REFLECTION"));
        reflect("ada", CapstoneTestTeams.COMM, "{\"text\":\"" + "x".repeat(2001) + "\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.reason").value("REFLECTION_TOO_LONG"));
        reflect("stranger", CapstoneTestTeams.COMM, "{\"text\":\"hi\"}").andExpect(status().isForbidden());
        verify(school.store.groupChats, never()).publishRecord(anyLong(), anyString(), any());

        when(school.store.groupChats.publishRecord(anyLong(), anyString(), any()))
                .thenThrow(new MessagesStorageUnavailableException(new RuntimeException("S3 is down")));
        reflect("ada", CapstoneTestTeams.COMM, "{\"text\":\"we shipped\"}")
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.reason").value("CHAT_UNAVAILABLE"));
    }

    @Test
    void everyRouteNeedsCallsOn() throws Exception {
        open(new CallTestStore());
        school.store.properties.setEnabled(false);

        read("ada", CapstoneTestTeams.COMM)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("calls_disabled"));
        save("ada", CapstoneTestTeams.COMM, NOTES).andExpect(status().isNotFound());
    }
}
