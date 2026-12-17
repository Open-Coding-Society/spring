package com.open.spring.mvc.calls.video;

import java.util.HashSet;
import java.util.Set;

import org.springframework.http.MediaType;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.sharing.CallSeats;
import com.open.spring.mvc.person.Person;

/**
 * A call in group 12 for the in-call tools' tests: a teacher (a moderator), a mentor, two students in
 * the group and one who isn't, over a CallTestStore on Galène or the mesh. Each tool's test builds its
 * controller over seats() and calls send().
 */
public final class InCallTestCall {

    public static final String ORIGIN = "http://localhost:4500";

    public final CallTestStore store;
    public final CallSeats seats;
    public final Person teacher;
    public final Person mentor;
    public final Person ada;
    public final Person niko;
    public final Person stranger;
    public final CallRoomEntity room;
    private MockMvc mvc;

    private InCallTestCall(CallTestStore store) {
        this.store = store;
        teacher = store.person(1, "teacher", "ROLE_USER", "ROLE_TEACHER");
        ada = store.person(2, "ada", "ROLE_USER", "ROLE_STUDENT");
        niko = store.person(3, "niko", "ROLE_USER", "ROLE_STUDENT");
        stranger = store.person(4, "stranger", "ROLE_USER", "ROLE_STUDENT");
        mentor = store.person(5, "mentor", "ROLE_USER", "ROLE_MENTOR");
        store.group(12, "Binary Beasts", ada, niko, mentor);
        seats = new CallSeats(store.service, store.tokens, store.presence, store.policy);
        room = store.service.openFor(teacher, CallContextType.GROUP, "12", null);
    }

    public static InCallTestCall galene() {
        return new InCallTestCall(new CallTestStore());
    }

    public static InCallTestCall mesh() {
        return new InCallTestCall(CallTestStore.mesh());
    }

    public long id() {
        return room.getId();
    }

    public String roomName() {
        return room.getRoomName();
    }

    public static String identity(Person person) {
        return CallTestStore.identityOf(person.getUid());
    }

    /** This person joins the call, as their page does once Spring hands out their pass. */
    public void joins(Person person) {
        Set<String> roles = new HashSet<>(store.tokens.participant(person).roles());
        CallParticipant participant = new CallParticipant(identity(person), person.getUid(), roles);
        store.presence.rememberPass(participant);
        store.connections.joined(roomName(), "c-" + person.getUid(), participant.identity());
    }

    /** MockMvc over these controllers, with the calls advice, JSON and bytes (a still) as Spring wires them. */
    public InCallTestCall serve(Object... controllers) {
        mvc = MockMvcBuilders.standaloneSetup(controllers)
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new ByteArrayHttpMessageConverter(),
                        new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json().build()))
                .build();
        return this;
    }

    /** The calls controller the tools' controllers sign people in through. */
    public CallApiRestController calls() {
        return store.controller();
    }

    public ResultActions send(MockHttpServletRequestBuilder request, Person person) throws Exception {
        return mvc.perform(request.principal(CallTestStore.login(person)).header("Origin", ORIGIN)
                .header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON));
    }

    public ResultActions get(String path, Person person) throws Exception {
        return send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path), person);
    }
}
