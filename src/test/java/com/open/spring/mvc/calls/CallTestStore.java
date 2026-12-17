package com.open.spring.mvc.calls;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;

import com.open.spring.mvc.calls.display.CallDisplayService;
import com.open.spring.mvc.calls.kit.CallKit;
import com.open.spring.mvc.calls.kit.CallServiceIdentities;
import com.open.spring.mvc.calls.lifecycle.CallLifecycle;
import com.open.spring.mvc.calls.mentors.MentorCallAccess;
import com.open.spring.mvc.calls.relay.CallHandChannel;
import com.open.spring.mvc.calls.relay.CallRelayRestController;
import com.open.spring.mvc.calls.relay.CallRelayService;
import com.open.spring.mvc.calls.security.CallRateLimits;
import com.open.spring.mvc.calls.settings.CallSettingsRestController;
import com.open.spring.mvc.calls.settings.CallSettingsService;
import com.open.spring.mvc.directmessages.DirectMessageConversation;
import com.open.spring.mvc.directmessages.DirectMessageConversationJpaRepository;
import com.open.spring.mvc.directmessages.DirectMessageService;
import com.open.spring.mvc.groups.ClassGroupMembershipService;
import com.open.spring.mvc.groups.CourseGroupProperties;
import com.open.spring.mvc.groups.GroupChatRealtimeService;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

import jakarta.persistence.PersistenceException;

/**
 * The call_room table and the people, groups and DM conversations it points at, as in-memory maps
 * behind Mockito repositories (as UiBuilderTestStore does), so the real CallRoomService and
 * controller run without a database. CallRoomPersistenceTest runs the entity on real SQLite.
 * Galène is a mock that sends every kick and list it is asked to, or, given a Connector, the real
 * GaleneModerators over that stand-in server.
 * <p>
 * A feature's tests, in any package, add the feature's beans to the store's kit (with(bean), or
 * kit.add(bean)): its CallRoomStateSection, CallRelayChannel, CallMembershipRule and the rest are then
 * read by the real call services, as Spring would find them. Nothing here needs editing for a feature.
 * The lifecycle events the services publish are kept in published(). MentorCallAccess is always in the kit.
 */
public final class CallTestStore {

    public static final String GALENE_URL = "https://galene.example.test";
    public static final String GALENE_KEY = GaleneTokensTest.KEY;

    public final CallRoomJpaRepository rooms = mock(CallRoomJpaRepository.class);
    public final GroupsJpaRepository groups = mock(GroupsJpaRepository.class);
    public final DirectMessageConversationJpaRepository conversations = mock(DirectMessageConversationJpaRepository.class);
    public final DirectMessageService directMessages = mock(DirectMessageService.class);
    public final PersonJpaRepository people = mock(PersonJpaRepository.class);
    public final CourseGroupProperties courses = new CourseGroupProperties();
    public final CallsProperties properties = new CallsProperties();
    public final CallPolicySettings policy = new CallPolicySettings();
    public final CallPresence presence = new CallPresence();
    public final CallAttendanceJpaRepository attendance = mock(CallAttendanceJpaRepository.class);
    public final ManualCallScheduler scheduler = new ManualCallScheduler();
    public final GaleneModerators galene; // null in a mesh store
    /** A mesh store's relay (CallTestStore.mesh()), and every frame it sent: topic, then frame. */
    public final MeshRelay mesh;
    public final List<Map.Entry<String, Object>> meshFrames = new ArrayList<>();
    public final SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
    public final CallEvents events = new CallEvents(messaging);
    public final CallRoomService service;
    public final CallSupervisor supervisor;
    public final CallTokenService tokens;
    public final CallAttendanceService attendanceService;
    public final CallDirectory directory;
    public final CallConnectionService connections;
    public final CallModerationService moderation;
    public final CallLiveService live;
    /** The group chats a call's record is written into (CallRecords). */
    public final GroupChatRealtimeService groupChats = mock(GroupChatRealtimeService.class);
    public final CallRecords records;
    /** Every feature's beans the call services read (sections, channels, rules...): add a feature's with with(). */
    public final CallKit kit = new CallKit();
    public final CallRules rules;
    public final CallLifecycle lifecycle;
    public final CallServiceIdentities services;
    public final CallDisplayService display;
    public final CallRateLimits limits = new CallRateLimits(scheduler.clock);
    public final CallRelayService relay;
    /** The application events the call services published, in order (the lifecycle events). */
    private final List<Object> published = new ArrayList<>();
    // The records' writes, held until writeRecords() runs them, as their own thread would.
    private final List<Runnable> pendingRecords = new ArrayList<>();
    private final List<CallAttendanceEntity> attendanceRows = new ArrayList<>();
    private long nextAttendanceId = 1;

    private final Map<Long, CallRoomEntity> roomRows = new LinkedHashMap<>();
    private final Map<Long, Groups> groupRows = new LinkedHashMap<>();
    private final Map<Long, List<Long>> groupMemberIds = new HashMap<>();
    private final Map<Long, DirectMessageConversation> conversationRows = new HashMap<>();
    private final Map<String, Person> peopleByUid = new HashMap<>();
    private final Map<Long, Person> peopleById = new HashMap<>();
    private long nextRoomId = 1;
    private CallRoomEntity savingElsewhere;
    private boolean tableMissing;

    public CallTestStore() {
        this(null);
    }

    CallTestStore(GaleneModerators.Connector connector) {
        this(connector, false);
    }

    /** A store whose calls the browsers carry themselves: the real MeshRelay, recording what it sends. */
    public static CallTestStore mesh() {
        return new CallTestStore(null, true);
    }

    private CallTestStore(GaleneModerators.Connector connector, boolean meshCalls) {
        courses.setClassGroups(List.of("CSA", "CSP"));
        properties.setEnabled(true);
        properties.setMedia(meshCalls ? CallsProperties.MESH : CallsProperties.GALENE);
        properties.getMesh().setKey(GALENE_KEY); // so identityOf names people the same in both
        properties.setAllowedOrigins(List.of("https://pages.opencodingsociety.com", "http://localhost:4500"));
        properties.setPurposes(List.of("meeting", "standup"));
        properties.getGalene().setUrl(GALENE_URL);
        properties.getGalene().setKey(GALENE_KEY);
        properties.setTokenTtlSeconds(60);
        policy.setSupervisorRoles(List.of("ROLE_TEACHER", "ROLE_ADMIN"));
        policy.setMinorRoles(List.of("ROLE_STUDENT"));
        policy.setSupervisedRoles(List.of("ROLE_MENTOR"));
        policy.setModeratorRoles(List.of("ROLE_TEACHER", "ROLE_ADMIN"));
        policy.setOneAdultOneMinor(CallPolicySettings.OneAdultOneMinor.ALLOW_AND_LIST);

        when(people.findByUid(anyString())).thenAnswer(call -> peopleByUid.get(call.<String>getArgument(0)));
        // What MentorAccess reads to decide a mentor's groups: the members, as people.
        when(groups.findMembersOf(anyLong())).thenAnswer(call -> groupMemberIds
                .getOrDefault(call.<Long>getArgument(0), List.of()).stream()
                .map(peopleById::get)
                .toList());
        when(groups.findById(anyLong())).thenAnswer(call -> Optional.ofNullable(groupRows.get(call.<Long>getArgument(0))));
        when(groups.findByName(anyString())).thenAnswer(call -> groupRows.values().stream()
                .filter(group -> group.getName().equals(call.getArgument(0)))
                .findFirst());
        when(groups.findGroupsByPersonId(anyLong())).thenAnswer(call -> groupRows.values().stream()
                .filter(group -> groupMemberIds.get(group.getId()).contains(call.<Long>getArgument(0)))
                .toList());
        when(conversations.findById(anyLong()))
                .thenAnswer(call -> Optional.ofNullable(conversationRows.get(call.<Long>getArgument(0))));
        // DirectMessageService's own rule: a participant is in the conversation's list, compared by id.
        when(directMessages.isParticipant(any(), any())).thenAnswer(call -> {
            DirectMessageConversation conversation = call.getArgument(0);
            Person person = call.getArgument(1);
            return conversation.getParticipants().stream().anyMatch(p -> p.getId().equals(person.getId()));
        });
        when(rooms.findById(anyLong())).thenAnswer(call -> {
            failIfTableIsMissing();
            return Optional.ofNullable(roomRows.get(call.<Long>getArgument(0)));
        });
        when(rooms.findByContextTypeAndContextKey(any(), anyString())).thenAnswer(call -> {
            failIfTableIsMissing();
            return lookUp(call.getArgument(0), call.getArgument(1));
        });
        when(rooms.save(any(CallRoomEntity.class))).thenAnswer(call -> save(call.getArgument(0)));
        when(rooms.findByRoomName(anyString())).thenAnswer(call -> roomRows.values().stream()
                .filter(room -> room.getRoomName().equals(call.getArgument(0)))
                .findFirst());
        when(attendance.save(any(CallAttendanceEntity.class))).thenAnswer(call -> saveAttendance(call.getArgument(0)));
        when(attendance.saveAll(any())).thenAnswer(call -> {
            List<CallAttendanceEntity> saved = new ArrayList<>();
            for (CallAttendanceEntity row : call.<Iterable<CallAttendanceEntity>>getArgument(0)) {
                saved.add(saveAttendance(row));
            }
            return saved;
        });
        when(attendance.findFirstByCallRoomIdAndIdentityAndLeftAtIsNull(anyLong(), anyString()))
                .thenAnswer(call -> attendanceRows.stream()
                        .filter(row -> row.getCallRoomId().equals(call.getArgument(0))
                                && row.getIdentity().equals(call.getArgument(1)) && row.getLeftAt() == null)
                        .findFirst());
        when(attendance.findByCallRoomIdAndLeftAtIsNull(anyLong())).thenAnswer(call -> attendanceRows.stream()
                .filter(row -> row.getCallRoomId().equals(call.getArgument(0)) && row.getLeftAt() == null)
                .toList());
        when(attendance.findByCallRoomIdAndLeftAtGreaterThanEqualOrderByJoinedAtAsc(anyLong(), any()))
                .thenAnswer(call -> attendanceRows.stream()
                        .filter(row -> row.getCallRoomId().equals(call.getArgument(0)) && row.getLeftAt() != null
                                && !row.getLeftAt().isBefore(call.getArgument(1)))
                        .sorted(Comparator.comparing(CallAttendanceEntity::getJoinedAt))
                        .toList());

        CallMedia media;
        if (meshCalls) {
            galene = null;
            mesh = new MeshRelay(properties, scheduler, scheduler.clock, this::connectionService,
                    (topic, frame) -> meshFrames.add(Map.entry(topic, frame)));
            media = mesh;
        } else if (connector == null) {
            mesh = null;
            galene = mock(GaleneModerators.class);
            when(galene.kick(anyString(), anyString(), anyString())).thenReturn(true);
            when(galene.kickConnection(anyString(), anyString(), anyString())).thenReturn(true);
            when(galene.publish(anyString(), any())).thenReturn(true);
            when(galene.relay(anyString(), any(), any(), anyBoolean())).thenReturn(true);
            media = galene;
        } else {
            // The registry reaches the connection service through a method: it is made just below.
            mesh = null;
            galene = new GaleneModerators(properties, scheduler, scheduler.clock, this::connectionService, connector,
                    Duration.ofMillis(50));
            media = galene;
        }
        kit.add(new MentorCallAccess(new MentorAccess(groups, new ClassGroupMembershipService(groups, people, courses))));
        rules = new CallRules(presence, policy, kit);
        service = new CallRoomService(rooms, groups, conversations, directMessages, courses, properties, policy, kit);
        supervisor = new CallSupervisor(presence, rules, policy, media, scheduler, scheduler.clock);
        directory = new CallDirectory(presence, supervisor, media, people, policy, properties, rules, kit, rooms,
                scheduler.clock);
        attendanceService = new CallAttendanceService(attendance, properties);
        records = new CallRecords(attendance, people, groups, groupChats, directMessages, pendingRecords::add);
        ApplicationEventPublisher publisher = published::add;
        lifecycle = new CallLifecycle(publisher, attendance, people);
        connections = new CallConnectionService(rooms, presence, attendanceService, supervisor, directory, media,
                events, properties, scheduler, records, rules, kit, lifecycle);
        tokens = new CallTokenService(service, presence, supervisor, media, properties, policy, rules);
        moderation = new CallModerationService(service, presence, supervisor, directory, media, connections,
                properties, policy, rules);
        services = new CallServiceIdentities(presence, properties);
        display = new CallDisplayService(service, presence, directory, media, tokens, properties, policy);
        relay = new CallRelayService(service, presence, tokens, media, kit, limits, scheduler.clock);
        kit.add(new CallHandChannel(presence, directory, properties, policy));
        live = new CallLiveService(rooms, service, presence, groups, policy);
        when(rooms.findByState(any())).thenAnswer(call -> roomRows.values().stream()
                .filter(room -> room.getState() == call.getArgument(0))
                .toList());
    }

    private GaleneEvents connectionService() {
        return connections;
    }

    /** What carries this store's calls: Galene's moderators, or the mesh relay in a mesh store. */
    public CallMedia transport() {
        return galene != null ? galene : mesh;
    }

    /** Adds a feature's bean (a section, a relay channel, a rule...) for the call services to find; returns the store. */
    public CallTestStore with(Object bean) {
        kit.add(bean);
        return this;
    }

    /** The application events the call services published so far, in order. */
    public List<Object> published() {
        return List.copyOf(published);
    }

    /** The mesh routes over this store (a mesh store only), as Spring wires them. */
    public CallMeshRestController meshController(CallApiRestController calls) {
        return new CallMeshRestController(calls, service, tokens, mesh);
    }

    /** The /api/calls controller over this store, as Spring wires it, on the scheduler's clock. */
    public CallApiRestController controller() {
        return new CallApiRestController(properties, new CallRequestGuard(properties), service, tokens, moderation,
                live, presence, people, records, display, rules, policy, scheduler.clock);
    }

    /** GET /api/calls/settings and /settings/public over this store, as Spring wires them. */
    public CallSettingsRestController settingsController(CallApiRestController calls) {
        return new CallSettingsRestController(calls, new CallSettingsService(properties, kit));
    }

    /** POST /api/calls/relay over this store, as Spring wires it. */
    public CallRelayRestController relayController(CallApiRestController calls) {
        return new CallRelayRestController(calls, relay);
    }

    /** The calls advice, reading this store's settings through a provider as Spring hands them over. */
    public CallExceptionHandler exceptionHandler() {
        return new CallExceptionHandler(new StaticListableBeanFactory(Map.of("callsProperties", properties))
                .getBeanProvider(CallsProperties.class));
    }

    /** This person's identity in Galène, as Spring names them with this store's key. */
    public static String identityOf(String uid) {
        return CallIdentity.of(uid, GALENE_KEY);
    }

    /** What the call services hear from the media: a join, a leave, a catch-up (for tests in other packages). */
    public GaleneEvents media() {
        return connections;
    }

    public List<CallAttendanceEntity> attendanceRows() {
        return List.copyOf(attendanceRows);
    }

    /** Runs the call records' writes waiting so far, in order, as their thread would. */
    public void writeRecords() {
        List<Runnable> waiting = List.copyOf(pendingRecords);
        pendingRecords.clear();
        waiting.forEach(Runnable::run);
    }

    private CallAttendanceEntity saveAttendance(CallAttendanceEntity row) {
        if (row.getId() == null) {
            row.setId(nextAttendanceId++);
            attendanceRows.add(row);
        }
        return row;
    }

    // ---- people, groups and conversations ----

    public Person person(long id, String uid, String... roles) {
        Person person = new Person();
        ReflectionTestUtils.setField(person, "id", id);
        person.setUid(uid);
        person.setName(uid);
        person.setRoles(new ArrayList<>(Arrays.asList(roles)));
        peopleByUid.put(uid, person);
        peopleById.put(id, person);
        return person;
    }

    public Groups group(long id, String name, Person... members) {
        Groups group = new Groups();
        ReflectionTestUtils.setField(group, "id", id);
        group.setName(name);
        groupRows.put(id, group);
        groupMemberIds.put(id, Arrays.stream(members).map(Person::getId).toList());
        return group;
    }

    public DirectMessageConversation conversation(long id, Person... participants) {
        DirectMessageConversation conversation = new DirectMessageConversation(new ArrayList<>(List.of(participants)));
        ReflectionTestUtils.setField(conversation, "id", id);
        conversationRows.put(id, conversation);
        return conversation;
    }

    /** The login a JWT cookie gives this person: their uid and their roles. */
    public static UsernamePasswordAuthenticationToken login(Person person) {
        return new UsernamePasswordAuthenticationToken(person.getUid(), null,
                person.getRoles().stream().map(SimpleGrantedAuthority::new).toList());
    }

    // ---- the call_room table ----

    public int roomCount() {
        return roomRows.size();
    }

    public CallRoomEntity room(long id) {
        return roomRows.get(id);
    }

    /** As if CallRoomTableInitializer couldn't create call_room: every read of it fails. */
    void tableIsMissing() {
        tableMissing = true;
    }

    private void failIfTableIsMissing() {
        if (tableMissing) {
            throw new InvalidDataAccessResourceUsageException(
                    "[SQLITE_ERROR] SQL error or missing database (no such table: call_room)");
        }
    }

    /**
     * Another request opens this context's first room at the same moment: the next lookup misses it,
     * and it is saved just after, so this request's insert hits the unique (context_type, context_key) key.
     */
    CallRoomEntity anotherRequestOpensFirst(CallContextType type, String key) {
        savingElsewhere = CallRoomEntity.forContext(type, key, "racer");
        savingElsewhere.setPurpose("meeting");
        return savingElsewhere;
    }

    private Optional<CallRoomEntity> lookUp(CallContextType type, String key) {
        Optional<CallRoomEntity> found = rowFor(type, key);
        if (savingElsewhere != null && savingElsewhere.getContextType() == type && savingElsewhere.getContextKey().equals(key)) {
            CallRoomEntity winner = savingElsewhere;
            savingElsewhere = null;
            winner.setId(nextRoomId++);
            roomRows.put(winner.getId(), winner);
        }
        return found;
    }

    private CallRoomEntity save(CallRoomEntity room) {
        if (room.getId() == null) {
            if (rowFor(room.getContextType(), room.getContextKey()).isPresent()) {
                // What Hibernate's SQLite dialect raises for the unique key (CallRoomPersistenceTest);
                // MySQL raises a DataIntegrityViolationException instead.
                throw new JpaSystemException(new PersistenceException("could not execute statement "
                        + "[[SQLITE_CONSTRAINT_UNIQUE] A UNIQUE constraint failed "
                        + "(UNIQUE constraint failed: call_room.context_type, call_room.context_key)]"));
            }
            room.setId(nextRoomId++);
        }
        roomRows.put(room.getId(), room);
        return room;
    }

    private Optional<CallRoomEntity> rowFor(CallContextType type, String key) {
        return roomRows.values().stream()
                .filter(room -> room.getContextType() == type && room.getContextKey().equals(key))
                .findFirst();
    }
}
