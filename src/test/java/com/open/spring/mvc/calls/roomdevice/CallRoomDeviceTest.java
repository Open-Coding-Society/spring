package com.open.spring.mvc.calls.roomdevice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallIdentity;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallState;
import com.open.spring.mvc.calls.CallSupervisor;
import com.open.spring.mvc.calls.CallTestStore;
import com.open.spring.mvc.calls.CallTokenService;
import com.open.spring.mvc.calls.MeshRelay;
import com.open.spring.mvc.calls.pairing.CallDisplayPassService;
import com.open.spring.mvc.calls.pairing.PairingTestStore;
import com.open.spring.mvc.person.Person;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * The room joins the call: a paired TV's camera and mic, turned on by the teacher who paired it (or a
 * moderator of its room), get a present pass only while a teacher is connected, never count as a person
 * or a supervisor, leave with the last supervisor under Galène and the mesh alike, and take a place of
 * their own among a mesh call's max-people.
 */
class CallRoomDeviceTest {

    private static final String ORIGIN = "http://localhost:4500";
    private static final ObjectMapper JSON = new ObjectMapper();

    private CallTestStore store;
    private PairingTestStore pairing;
    private RoomDeviceProperties settings;
    private RoomDeviceService devices;
    private MockMvc mvc;
    private Person teacher;
    private Person otherTeacher;
    private Person ada;
    private long screenId;
    private String tvKey;
    private CallRoomEntity room;

    @BeforeEach
    void setUp() throws Exception {
        use(new CallTestStore());
    }

    private void use(CallTestStore calls) throws Exception {
        store = calls;
        pairing = new PairingTestStore(store);
        ada = store.person(1, "ada", "ROLE_USER", "ROLE_STUDENT");
        teacher = store.person(4, "mort", "ROLE_USER", "ROLE_TEACHER");
        otherTeacher = store.person(5, "grace", "ROLE_USER", "ROLE_TEACHER");
        store.group(12, "Binary Beasts", ada, teacher);
        settings = new RoomDeviceProperties();
        settings.setEnabled(true);
        devices = new RoomDeviceService(pairing.table, pairing.claims, store.service, store.services, new RoomDeviceKind(),
                store.presence, store.rules, store.transport(), store.properties, store.policy, settings, store.scheduler.clock);
        store.with(new RoomDevicePassGuard(devices));
        store.with(new RoomDeviceRoomPass(devices));
        mvc = MockMvcBuilders.standaloneSetup(pairing.controller(), new RoomDeviceRestController(store.controller(), devices))
                .setControllerAdvice(store.exceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(Jackson2ObjectMapperBuilder.json()
                        .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build()))
                .build();
        JsonNode tv = read(mvc.perform(page(post("/api/calls/displays/codes"))).andExpect(status().isOk()));
        tvKey = tv.get("deviceKey").asText();
        JsonNode screen = read(mvc.perform(page(post("/api/calls/displays/claim")).principal(CallTestStore.login(teacher))
                .content("{\"code\":\"" + tv.get("code").asText() + "\",\"contextType\":\"GROUP\",\"contextKey\":\"12\","
                        + "\"name\":\"Room 210 TV\"}"))
                .andExpect(status().isOk()));
        screenId = screen.get("id").asLong();
        room = store.rooms.findByContextTypeAndContextKey(CallContextType.GROUP, "12").orElseThrow();
        room.setState(CallState.LIVE);
    }

    private static MockHttpServletRequestBuilder page(MockHttpServletRequestBuilder request) {
        return request.header("Origin", ORIGIN).header("X-Origin", "client").contentType(MediaType.APPLICATION_JSON);
    }

    private ResultActions turn(Person who, boolean on) throws Exception {
        return mvc.perform(page(put("/api/calls/displays/" + screenId + "/room-device")).principal(CallTestStore.login(who))
                .content("{\"enabled\":" + on + "}"));
    }

    private ResultActions state(Person who) throws Exception {
        return mvc.perform(page(get("/api/calls/displays/" + screenId + "/room-device")).principal(CallTestStore.login(who)));
    }

    private static JsonNode read(ResultActions result) throws Exception {
        return JSON.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private CallParticipant teacherWithAPass() {
        CallParticipant mort = new CallParticipant(CallTestStore.identityOf("mort"), "mort", Set.of("ROLE_TEACHER"));
        store.presence.rememberPass(mort);
        return mort;
    }

    private static Claims claimsOf(String token) {
        return Jwts.parser().verifyWith(Keys.hmacShaKeyFor(Base64.getUrlDecoder().decode(CallTestStore.GALENE_KEY)))
                .build().parseSignedClaims(token).getPayload();
    }

    // ---- turning it on ----

    @Test
    void offUntilTheSchoolTurnsItOn() throws Exception {
        settings.setEnabled(false);
        state(teacher).andExpect(status().isNotFound()).andExpect(jsonPath("$.reason").value("ROOM_DEVICE_OFF"));
        assertTrue(devices.presentPass(screenId, room).isEmpty());
    }

    @Test
    void theTeacherWhoPairedItOrAModeratorTurnsItOnAndAStudentCannot() throws Exception {
        state(teacher).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        turn(teacher, true).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
        state(otherTeacher).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
        turn(ada, false).andExpect(status().isForbidden()).andExpect(jsonPath("$.reason").value("NOT_YOURS"));
        turn(otherTeacher, false).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
    }

    // ---- joining the call ----

    @Test
    void aPresentPassOnlyWhileATeacherIsConnected() throws Exception {
        turn(teacher, true).andExpect(status().isOk());
        assertTrue(devices.presentPass(screenId, room).isEmpty(), "no teacher in the call yet");
        CallParticipant mort = teacherWithAPass();
        store.connections.joined(room.getRoomName(), "c-mort", mort.identity());

        CallTokenService.JoinToken pass = devices.presentPass(screenId, room).orElseThrow();

        Claims claims = claimsOf(pass.token());
        assertEquals("ocs/" + room.getRoomName(), pass.group());
        assertEquals(List.of("present"), claims.get("permissions"));
        assertEquals(CallIdentity.ofKind(RoomDeviceKind.KIND, "screen-" + screenId, CallTestStore.GALENE_KEY), claims.getSubject(),
                "the room's own name, never the teacher's");
        assertFalse(pass.canModerate());
    }

    @Test
    void theTvPassAnswerCarriesTheRoomPassOnlyWhenTheRoomDeviceMayJoin() throws Exception {
        assertNull(pairing.passes.pass(tvKey, true).roomPass(), "off until the school turns it on");
        store.scheduler.advance(Duration.ofSeconds(5));
        turn(teacher, true).andExpect(status().isOk());
        assertNull(pairing.passes.pass(tvKey, true).roomPass(), "no teacher in the call yet");
        store.scheduler.advance(Duration.ofSeconds(5));
        store.connections.joined(room.getRoomName(), "c-mort", teacherWithAPass().identity());

        store.scheduler.advance(Duration.ofSeconds(5));
        assertNull(pairing.passes.pass(tvKey, false).roomPass(), "a TV that only polls is not asking to join");
        store.scheduler.advance(Duration.ofSeconds(5));
        CallDisplayPassService.PassAnswer answer = pairing.passes.pass(tvKey, true);

        assertEquals(List.of("present"), claimsOf(answer.roomPass().token()).get("permissions"));
        assertNotNull(answer.pass(), "the TV keeps its watch pass beside the room's own");
        assertNotEquals(answer.pass().token(), answer.roomPass().token());
    }

    @Test
    void underTheMeshTheTvPassAnswerHasNoWatchPassButTheRoomPass() throws Exception {
        use(CallTestStore.mesh());
        turn(teacher, true).andExpect(status().isOk());
        MeshRelay.Joined teacherIn = store.mesh.join(room.getRoomName(), teacherWithAPass().identity(),
                store.mesh.issuePass(room.getRoomName(), CallTestStore.identityOf("mort")));
        assertNotNull(teacherIn);

        CallDisplayPassService.PassAnswer answer = pairing.passes.pass(tvKey, true);

        assertNull(answer.pass());
        assertEquals("mesh", answer.roomPass().media());
    }

    @Test
    void theRoomDeviceIsNotSupervisionAndLeavesWithTheLastSupervisorUnderGalene() throws Exception {
        turn(teacher, true).andExpect(status().isOk());
        CallParticipant mort = teacherWithAPass();
        store.connections.joined(room.getRoomName(), "c-mort", mort.identity());
        String device = claimsOf(devices.presentPass(screenId, room).orElseThrow().token()).getSubject();
        store.connections.joined(room.getRoomName(), "c-room", device);
        assertTrue(devices.isLive(room.getRoomName()));
        assertEquals(List.of(mort), List.copyOf(store.presence.present(room.getRoomName())), "never counted as a person");

        store.connections.left(room.getRoomName(), "c-mort", mort.identity());
        store.scheduler.runDue();

        assertFalse(store.rules.hasSupervisor(room.getRoomName()), "the room device is not supervision");
        verify(store.galene, atLeastOnce()).kick(room.getRoomName(), device, CallSupervisor.WAITING_FOR_SUPERVISOR);
    }

    @Test
    void turningItOffSendsItOutAndItsPassGetsNobodyIn() throws Exception {
        turn(teacher, true).andExpect(status().isOk());
        CallParticipant mort = teacherWithAPass();
        store.connections.joined(room.getRoomName(), "c-mort", mort.identity());
        String device = claimsOf(devices.presentPass(screenId, room).orElseThrow().token()).getSubject();

        turn(teacher, false).andExpect(status().isOk());

        verify(store.galene, atLeastOnce()).kick(room.getRoomName(), device, RoomDeviceService.UNPAIRED_REASON);
        assertFalse(devices.admits(device, room.getRoomName()) && store.services.isService(device));
        assertTrue(devices.presentPass(screenId, room).isEmpty());
    }

    @Test
    void itsPassIsGoodOnlyInItsOwnRoom() throws Exception {
        turn(teacher, true).andExpect(status().isOk());
        CallParticipant mort = teacherWithAPass();
        store.connections.joined(room.getRoomName(), "c-mort", mort.identity());
        String device = claimsOf(devices.presentPass(screenId, room).orElseThrow().token()).getSubject();

        assertTrue(devices.admits(device, room.getRoomName()));
        assertFalse(devices.admits(device, "another-room"));
        assertTrue(devices.admits("someone-else", "another-room"), "a pass it doesn't know is for the other guards");
    }

    @Test
    void underTheMeshItLeavesWithTheLastSupervisorAndTakesAPlace() throws Exception {
        use(CallTestStore.mesh());
        store.properties.getMesh().setMaxPeople(2);
        turn(teacher, true).andExpect(status().isOk());
        CallParticipant mort = teacherWithAPass();
        MeshRelay.Joined teacherIn = store.mesh.join(room.getRoomName(), mort.identity(),
                store.mesh.issuePass(room.getRoomName(), mort.identity()));

        CallTokenService.JoinToken pass = devices.presentPass(screenId, room).orElseThrow();
        assertEquals("mesh", pass.media());
        String device = store.services.register(new RoomDeviceKind(), "screen-" + screenId).identity();
        MeshRelay.Joined deviceIn = store.mesh.join(room.getRoomName(), device, pass.token());

        CallException full = assertThrows(CallException.class,
                () -> store.mesh.issuePass(room.getRoomName(), CallTestStore.identityOf("ada")));
        assertEquals("ROOM_FULL", full.getReason());

        store.mesh.leave(room.getRoomName(), mort.identity(), teacherIn.connection());
        store.scheduler.runDue();

        Object last = store.meshFrames.stream()
                .filter(frame -> frame.getKey().equals(MeshRelay.TOPIC + deviceIn.inbox()))
                .reduce((first, second) -> second).orElseThrow().getValue();
        assertEquals("kicked", ((Map<?, ?>) last).get("type"));
        assertEquals(CallSupervisor.WAITING_FOR_SUPERVISOR, ((Map<?, ?>) last).get("reason"));
    }

    @Test
    void aFullMeshCallGetsNoRoomDevice() throws Exception {
        use(CallTestStore.mesh());
        store.properties.getMesh().setMaxPeople(2);
        turn(teacher, true).andExpect(status().isOk());
        CallParticipant mort = teacherWithAPass();
        store.mesh.join(room.getRoomName(), mort.identity(), store.mesh.issuePass(room.getRoomName(), mort.identity()));
        CallParticipant adaInCall = new CallParticipant(CallTestStore.identityOf("ada"), "ada", Set.of("ROLE_STUDENT"));
        store.presence.rememberPass(adaInCall);
        store.mesh.join(room.getRoomName(), adaInCall.identity(), store.mesh.issuePass(room.getRoomName(), adaInCall.identity()));

        assertTrue(devices.presentPass(screenId, room).isEmpty());
    }

    // ---- what the TV and the call pages read ----

    @Test
    void theRoomDeviceSectionsSayWhenItIsLive() throws Exception {
        RoomDeviceSections sections = new RoomDeviceSections();
        var state = sections.roomDeviceState(devices, settings);
        var feed = sections.roomDeviceFeed(devices, settings);
        assertEquals(Map.of("live", false), state.stateFor(room).orElseThrow());
        turn(teacher, true).andExpect(status().isOk());
        CallParticipant mort = teacherWithAPass();
        store.connections.joined(room.getRoomName(), "c-mort", mort.identity());
        String device = claimsOf(devices.presentPass(screenId, room).orElseThrow().token()).getSubject();
        store.connections.joined(room.getRoomName(), "c-room", device);

        assertEquals(Map.of("live", true), state.stateFor(room).orElseThrow());
        assertEquals(Map.of("live", true), feed.feedFor(room, store.scheduler.clock.instant(), true).orElseThrow());
        settings.setEnabled(false);
        assertTrue(state.stateFor(room).isEmpty());
        assertEquals(false, sections.roomDeviceEnabled(settings).value());
    }
}
