package com.open.spring.mvc.calls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Spring's operator connection to one room, against Galène's protocol (galene-protocol.md) over a stand-in socket. */
class GaleneModeratorTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** What the moderator sends, and whether it closed the socket. */
    static final class FakeSocket implements GaleneModerator.Socket {
        final List<JsonNode> sent = new ArrayList<>();
        boolean closed;

        @Override
        public boolean send(String text) {
            try {
                sent.add(JSON.readTree(text));
            } catch (Exception e) {
                throw new AssertionError("not JSON: " + text, e);
            }
            return !closed;
        }

        @Override
        public void close() {
            closed = true;
        }

        JsonNode last() {
            return sent.get(sent.size() - 1);
        }

        List<JsonNode> ofType(String type) {
            return sent.stream().filter(message -> message.path("type").asText().equals(type)).toList();
        }
    }

    /** What the moderator tells the registry. */
    static final class Heard implements GaleneModerator.Listener {
        final List<String> events = new ArrayList<>();
        Map<String, String> roster;

        @Override
        public void synced(GaleneModerator moderator, Map<String, String> connections) {
            roster = connections;
            events.add("synced " + moderator.room() + " " + connections);
        }

        @Override
        public void joined(GaleneModerator moderator, String connection, String identity) {
            events.add("joined " + connection + " " + identity);
        }

        @Override
        public void left(GaleneModerator moderator, String connection, String identity) {
            events.add("left " + connection + " " + identity);
        }

        @Override
        public void closed(GaleneModerator moderator) {
            events.add("closed");
        }
    }

    private FakeSocket socket;
    private Heard heard;
    private GaleneModerator moderator;

    @BeforeEach
    void setUp() {
        socket = new FakeSocket();
        heard = new Heard();
        moderator = new GaleneModerator("room-uuid", "ocs/room-uuid", () -> "the-pass", heard);
        moderator.opened(socket);
    }

    private void server(String json) {
        moderator.received(json.replace('\'', '"'));
    }

    /** The server's handshake, joined, then the roster Galène queues for a new client: itself first. */
    private void joinWith(String... users) {
        server("{'type':'handshake','version':['2']}");
        server("{'type':'joined','kind':'join','group':'ocs/room-uuid','username':'spring','permissions':['op']}");
        server("{'type':'user','kind':'add','id':'" + moderator.id() + "','username':'spring','permissions':['op']}");
        for (String user : users) {
            String[] parts = user.split("=");
            server("{'type':'user','kind':'add','id':'" + parts[0] + "','username':'" + parts[1] + "','permissions':['present']}");
        }
        server("{'type':'joined','kind':'change','group':'ocs/room-uuid','username':'spring','permissions':['op']}");
    }

    @Test
    void opensWithAHandshakeInItsOwnId() {
        JsonNode handshake = socket.sent.get(0);

        assertEquals("handshake", handshake.path("type").asText());
        assertEquals("2", handshake.path("version").get(0).asText());
        assertEquals(moderator.id(), handshake.path("id").asText());
        assertTrue(moderator.id().length() >= 16);
    }

    @Test
    void joinsItsRoomWithItsPassOnceTheServerAnswers() {
        server("{'type':'handshake','version':['2']}");

        JsonNode join = socket.last();
        assertEquals("join", join.path("type").asText());
        assertEquals("join", join.path("kind").asText());
        assertEquals("ocs/room-uuid", join.path("group").asText());
        assertEquals("the-pass", join.path("token").asText());
        assertFalse(join.has("password"));
    }

    @Test
    void knowsTheWholeRoomOnlyAfterGalenesAnswerToASetdataItSendsOnJoining() {
        server("{'type':'handshake','version':['2']}");
        server("{'type':'joined','kind':'join','group':'ocs/room-uuid','username':'spring','permissions':['op']}");

        JsonNode marker = socket.last();
        assertEquals("groupaction", marker.path("type").asText());
        assertEquals("setdata", marker.path("kind").asText());
        assertEquals(moderator.id(), marker.path("source").asText());
        assertEquals("spring", marker.path("username").asText());
        assertFalse(moderator.isSynced());

        server("{'type':'user','kind':'add','id':'" + moderator.id() + "','username':'spring','permissions':['op']}");
        server("{'type':'user','kind':'add','id':'c1','username':'ident-ada','permissions':['present']}");
        server("{'type':'user','kind':'add','id':'c2','username':'ident-bo','permissions':['present']}");
        assertEquals(List.of(), heard.events);

        server("{'type':'joined','kind':'change','group':'ocs/room-uuid','username':'spring','permissions':['op']}");
        assertTrue(moderator.isSynced());
        assertEquals(Map.of("c1", "ident-ada", "c2", "ident-bo"), heard.roster);
        assertEquals(1, heard.events.size());
    }

    @Test
    void someoneWhoLeavesWhileTheRosterArrivesIsLeftOutOfIt() {
        server("{'type':'handshake','version':['2']}");
        server("{'type':'joined','kind':'join','group':'ocs/room-uuid','username':'spring','permissions':['op']}");
        server("{'type':'user','kind':'add','id':'c1','username':'ident-ada'}");
        server("{'type':'user','kind':'delete','id':'c1','username':'ident-ada'}");
        server("{'type':'joined','kind':'change','group':'ocs/room-uuid','username':'spring','permissions':['op']}");

        assertEquals(Map.of(), heard.roster);
    }

    @Test
    void afterTheRosterEachJoinAndLeaveIsReportedButNotItsOwn() {
        joinWith("c1=ident-ada");

        server("{'type':'user','kind':'add','id':'c2','username':'ident-bo'}");
        server("{'type':'user','kind':'delete','id':'c1','username':'ident-ada'}");
        server("{'type':'user','kind':'delete','id':'" + moderator.id() + "','username':'spring'}");
        server("{'type':'joined','kind':'change','group':'ocs/room-uuid','username':'spring','permissions':['op']}");

        assertEquals(List.of("synced room-uuid {c1=ident-ada}", "joined c2 ident-bo", "left c1 ident-ada"), heard.events);
        assertEquals(Map.of("c2", "ident-bo"), moderator.connections());
    }

    @Test
    void aKickGoesToEveryConnectionOfThatPersonWithSpringsReason() {
        joinWith("c1=ident-ada", "c2=ident-bo", "c3=ident-ada");

        assertTrue(moderator.kick("ident-ada", "PAUSED"));

        List<JsonNode> kicks = socket.ofType("useraction");
        assertEquals(2, kicks.size());
        assertEquals(List.of("c1", "c3"), kicks.stream().map(kick -> kick.path("dest").asText()).toList());
        for (JsonNode kick : kicks) {
            assertEquals("kick", kick.path("kind").asText());
            assertEquals("PAUSED", kick.path("value").asText());
            assertEquals(moderator.id(), kick.path("source").asText());
            assertEquals("spring", kick.path("username").asText());
        }
    }

    @Test
    void kickingSomeoneWhoIsNotThereSendsNothing() {
        joinWith("c1=ident-ada");

        assertTrue(moderator.kick("ident-zed", "REMOVED"));
        assertEquals(List.of(), socket.ofType("useraction"));
    }

    @Test
    void kickingFailsBeforeTheRosterIsKnown() {
        server("{'type':'handshake','version':['2']}");

        assertFalse(moderator.kick("ident-ada", "PAUSED"));
    }

    @Test
    void oneConnectionCanBeSentOutAlone() {
        joinWith("c1=ident-ada", "c2=ident-ada");

        assertTrue(moderator.kickConnection("c2", "WAITING_FOR_SUPERVISOR"));

        List<JsonNode> kicks = socket.ofType("useraction");
        assertEquals(1, kicks.size());
        assertEquals("c2", kicks.get(0).path("dest").asText());
        assertEquals("WAITING_FOR_SUPERVISOR", kicks.get(0).path("value").asText());
    }

    @Test
    void aConnectionThatAlreadyLeftIsNotSentOut() {
        joinWith("c1=ident-ada");
        server("{'type':'user','kind':'delete','id':'c1','username':'ident-ada'}");

        assertTrue(moderator.kickConnection("c1", "REJOIN"));
        assertEquals(List.of(), socket.ofType("useraction"));
    }

    @Test
    void sendingOneConnectionOutFailsBeforeTheRosterIsKnown() {
        server("{'type':'handshake','version':['2']}");

        assertFalse(moderator.kickConnection("c1", "REJOIN"));
    }

    @Test
    void kickingEveryonePassesOverItself() {
        joinWith("c1=ident-ada", "c2=ident-bo");

        assertTrue(moderator.kickEveryone("ENDED"));

        assertEquals(List.of("c1", "c2"), socket.ofType("useraction").stream().map(kick -> kick.path("dest").asText()).toList());
    }

    @Test
    void publishesTheRoomEnvelopeAsTheRoomsGroupData() {
        joinWith("c1=ident-ada");
        Map<String, Object> people = new LinkedHashMap<>();
        people.put("ident-ada", Map.of("name", "Ada L", "roles", List.of("ROLE_TEACHER"), "paused", false));

        assertTrue(moderator.publish(Map.of("v", 1, "seq", 3, "people", people)));

        JsonNode setdata = socket.last();
        assertEquals("groupaction", setdata.path("type").asText());
        assertEquals("setdata", setdata.path("kind").asText());
        assertEquals(3, setdata.path("value").path("seq").asInt());
        assertEquals("Ada L", setdata.path("value").path("people").path("ident-ada").path("name").asText());
        assertEquals("ROLE_TEACHER", setdata.path("value").path("people").path("ident-ada").path("roles").get(0).asText());
    }

    @Test
    void aSectionLeftOutOfTheNextEnvelopeIsDeletedFromTheGroupData() {
        joinWith();
        moderator.publish(Map.of("v", 1, "seq", 1, "people", Map.of(), "stage", Map.of("current", 0)));

        moderator.publish(Map.of("v", 1, "seq", 2, "people", Map.of()));

        JsonNode value = socket.last().path("value");
        assertTrue(value.has("stage"), "Galène merges group data, so a key it should drop is sent as null");
        assertTrue(value.path("stage").isNull());
        assertEquals(2, value.path("seq").asInt());
    }

    @Test
    void groupDataLeftFromBeforeSpringReconnectedIsDeletedByTheFirstEnvelope() {
        server("{'type':'handshake','version':['2']}");
        server("{'type':'joined','kind':'join','group':'ocs/room-uuid','username':'spring','permissions':['op'],"
                + "'data':{'v':1,'seq':9,'agenda':{'step':2}}}");
        server("{'type':'joined','kind':'change','group':'ocs/room-uuid','username':'spring','permissions':['op']}");

        moderator.publish(Map.of("v", 1, "seq", 1, "people", Map.of()));

        assertTrue(socket.last().path("value").path("agenda").isNull());
    }

    @Test
    void aRelayPostGoesToTheWholeRoomOrToEachConnectionOfOnePerson() {
        joinWith("c1=ident-ada", "c2=ident-niko", "c3=ident-ada");

        assertTrue(moderator.userMessage("ocs-relay", Map.of("channel", "pointer"), null));
        JsonNode toAll = socket.last();
        assertEquals("usermessage", toAll.path("type").asText());
        assertEquals("ocs-relay", toAll.path("kind").asText());
        assertEquals("", toAll.path("dest").asText(), "an empty dest is the whole group on Galène 1.2.2");
        assertEquals(moderator.id(), toAll.path("source").asText());
        assertEquals("pointer", toAll.path("value").path("channel").asText());

        assertTrue(moderator.userMessage("ocs-relay", Map.of("channel", "code"), "ident-ada"));
        assertEquals(List.of("c1", "c3"), socket.ofType("usermessage").stream().skip(1)
                .map(message -> message.path("dest").asText()).toList());
    }

    @Test
    void aRelayPostFailsBeforeTheRosterIsKnown() {
        assertFalse(moderator.userMessage("ocs-relay", Map.of(), null));
    }

    @Test
    void answersGalenesPing() {
        joinWith();

        server("{'type':'ping'}");

        assertEquals("pong", socket.last().path("type").asText());
    }

    @Test
    void aRefusedJoinClosesTheConnection() {
        server("{'type':'handshake','version':['2']}");
        server("{'type':'joined','kind':'fail','group':'ocs/room-uuid','error':'not-authorised','value':'not authorised'}");

        assertTrue(socket.closed);
        assertFalse(moderator.isSynced());
    }

    @Test
    void theSocketEndingIsReportedOnce() {
        joinWith("c1=ident-ada");

        moderator.closedBySocket();
        moderator.closedBySocket();

        assertEquals(List.of("synced room-uuid {c1=ident-ada}", "closed"), heard.events);
        assertFalse(moderator.isSynced());
        assertFalse(moderator.kick("ident-ada", "PAUSED"));
    }

    @Test
    void leavingSaysSoAndCloses() {
        joinWith("c1=ident-ada");

        moderator.leave();

        JsonNode leave = socket.last();
        assertEquals("join", leave.path("type").asText());
        assertEquals("leave", leave.path("kind").asText());
        assertEquals("ocs/room-uuid", leave.path("group").asText());
        assertTrue(socket.closed);
    }

    @Test
    void somethingThatIsNotJsonIsIgnored() {
        joinWith("c1=ident-ada");

        moderator.received("not json");
        server("{'type':'chat','value':'hi'}");

        assertEquals(List.of("synced room-uuid {c1=ident-ada}"), heard.events);
    }
}
