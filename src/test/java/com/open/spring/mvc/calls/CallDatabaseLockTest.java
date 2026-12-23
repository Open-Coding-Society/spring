package com.open.spring.mvc.calls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Joins, leaves and the end of a call while someone else is writing to the database, on a real
 * SQLite file with the live server's settings. SQLite has one writer at a time: a statement that
 * starts a transaction waits for the lock (3 seconds, the driver's default), but a transaction that
 * has already read fails at once. Runs the real mesh join, outside a test transaction.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({MeshRelay.class, CallConnectionService.class, CallAttendanceService.class, CallPresence.class,
        CallSupervisor.class, CallDirectory.class, CallEvents.class, CallExecutorScheduler.class,
        CallsProperties.class, CallPolicySettings.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CallDatabaseLockTest {

    private static final Path DATABASE = createDatabaseFile();
    /** Long enough for the call's write to meet the lock, and well inside the time SQLite waits for it. */
    private static final Duration A_MOMENT = Duration.ofMillis(300);
    private static final Duration LONGER_THAN_SQLITE_WAITS = Duration.ofSeconds(5);

    @DynamicPropertySource
    static void sqlite(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + DATABASE + "?journal_mode=WAL");
        registry.add("spring.datasource.driver-class-name", () -> "org.sqlite.JDBC");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.community.dialect.SQLiteDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
    }

    private static Path createDatabaseFile() {
        try {
            return Files.createTempFile("calls-lock-test", ".db");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void deleteDatabase() throws IOException {
        Files.deleteIfExists(DATABASE);
        Files.deleteIfExists(Path.of(DATABASE + "-wal"));
        Files.deleteIfExists(Path.of(DATABASE + "-shm"));
    }

    @MockitoBean private SimpMessagingTemplate messaging;
    @MockitoBean private CallRecords records;

    @Autowired private MeshRelay relay;
    @Autowired private CallConnectionService connections;
    @Autowired private CallPresence presence;
    @Autowired private CallScheduler scheduler;
    @Autowired private CallRoomJpaRepository rooms;
    @Autowired private CallAttendanceJpaRepository attendance;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbc;

    private CompletableFuture<Void> otherWrite = CompletableFuture.completedFuture(null);
    private String room;

    @AfterEach
    void otherWriteIsOver() throws Exception {
        otherWrite.get(10, TimeUnit.SECONDS);
    }

    @BeforeEach
    void setUp() {
        jdbc.execute("DELETE FROM call_attendance");
        jdbc.execute("DELETE FROM call_room");
        room = newRoom("12").getRoomName();
    }

    private CallRoomEntity newRoom(String key) {
        CallRoomEntity entity = CallRoomEntity.forContext(CallContextType.GROUP, key, "ada");
        entity.setPurpose("meeting");
        return rooms.save(entity);
    }

    /** Someone with a pass, as POST /api/calls/{id}/token leaves them. */
    private String passHolder(String uid) {
        presence.rememberPass(new CallParticipant("id-" + uid, uid, Set.of("ROLE_STUDENT")));
        return "id-" + uid;
    }

    private MeshRelay.Joined join(String uid) {
        String identity = passHolder(uid);
        return relay.join(room, identity, relay.issuePass(room, identity));
    }

    private void leave(MeshRelay.Joined page) {
        relay.leave(room, page.identity(), page.connection());
    }

    /** Waits for the leaves asked for so far: they run in turn on the calls' own thread. */
    private void leavesAreDone() throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        scheduler.schedule(done::countDown, Duration.ZERO);
        assertTrue(done.await(30, TimeUnit.SECONDS), "the calls' thread never got to it");
    }

    /** Another request that writes and takes this long to commit, on a thread of its own. Returns once it has the lock. */
    private void someoneElseWritesFor(Duration held) throws InterruptedException {
        CountDownLatch locked = new CountDownLatch(1);
        otherWrite = CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    jdbc.update("UPDATE call_room SET title = 'Renamed'");
                    locked.countDown();
                    try {
                        Thread.sleep(held.toMillis());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }));
        assertTrue(locked.await(10, TimeUnit.SECONDS), "the other write never got the lock");
    }

    private CallRoomEntity storedRoom() {
        return rooms.findByRoomName(room).orElseThrow();
    }

    /** The uids with an open attendance row in the room, in order. */
    private List<String> openRows() {
        return attendance.findByCallRoomIdAndLeftAtIsNull(storedRoom().getId()).stream()
                .map(CallAttendanceEntity::getUid).sorted().toList();
    }

    @Test
    void theFirstToJoinWaitsForAnotherWriteAndStartsTheCall() throws Exception {
        someoneElseWritesFor(A_MOMENT);

        join("ada");
        otherWrite.get(10, TimeUnit.SECONDS);

        assertEquals(List.of("ada"), openRows());
        assertEquals(CallState.LIVE, storedRoom().getState());
        assertNotNull(storedRoom().getStartedAt());
        assertEquals("Renamed", storedRoom().getTitle(), "starting the call undid the other write");
    }

    @Test
    void someoneWhoseAttendanceCantBeWrittenIsStillLetIn() throws Exception {
        join("ada");
        someoneElseWritesFor(LONGER_THAN_SQLITE_WAITS);

        MeshRelay.Joined niko = join("niko");

        assertEquals(1, niko.peers().size());
        assertEquals(Set.of("id-ada", "id-niko"), niko.people().keySet());
        assertEquals(2, presence.present(room).size());
        otherWrite.get(10, TimeUnit.SECONDS);
        assertEquals(List.of("ada"), openRows());
    }

    @Test
    void aLeaveWaitsForAnotherWriteAndClosesTheRow() throws Exception {
        MeshRelay.Joined ada = join("ada");
        join("niko");
        someoneElseWritesFor(A_MOMENT);

        leave(ada);
        leavesAreDone();
        otherWrite.get(10, TimeUnit.SECONDS);

        assertEquals(List.of("niko"), openRows());
    }

    @Test
    void aCatchUpWaitsForAnotherWriteAndRecordsWhoCameAndWent() throws Exception {
        join("ada");
        String mort = passHolder("mort");
        someoneElseWritesFor(A_MOMENT);

        connections.synced(room, Map.of("c-mort", mort));
        otherWrite.get(10, TimeUnit.SECONDS);

        assertEquals(List.of("mort"), openRows());
        assertEquals(CallState.LIVE, storedRoom().getState());
    }

    @Test
    void endingTheCallWaitsForAnotherWriteAndClosesEveryRow() throws Exception {
        join("ada");
        join("niko");
        CallRoomEntity live = storedRoom();
        someoneElseWritesFor(A_MOMENT);

        connections.finished(live);
        otherWrite.get(10, TimeUnit.SECONDS);

        assertEquals(List.of(), openRows());
        assertEquals(CallState.IDLE, storedRoom().getState());
        assertNotNull(storedRoom().getEndedAt());
        verify(records).ended(any());
    }

    @Test
    void aClassJoiningAndLeavingAtTheSameInstantAllGetInAndAreCountedOnce() throws Exception {
        int rounds = 5;
        ExecutorService pages = Executors.newFixedThreadPool(8);
        try {
            for (int round = 0; round < rounds; round++) {
                room = newRoom("race-" + round).getRoomName();

                List<MeshRelay.Joined> first = atOnce(pages, List.of(
                        () -> join("a"), () -> join("b"), () -> join("c"), () -> join("d"), () -> join("e")));
                atOnce(pages, List.of(
                        () -> join("f"), () -> join("g"), () -> join("h"),
                        () -> leaveAndReturn(first.get(0)), () -> leaveAndReturn(first.get(1))));
                leavesAreDone();

                assertEquals(6, presence.present(room).size());
                assertEquals(List.of("c", "d", "e", "f", "g", "h"), openRows());
                assertEquals(8, jdbc.queryForObject("SELECT COUNT(*) FROM call_attendance WHERE call_room_id = ?",
                        Integer.class, storedRoom().getId()));
                assertEquals(CallState.LIVE, storedRoom().getState());
            }
        } finally {
            pages.shutdownNow();
        }
        verify(records, times(rounds)).started(any(), any()); // each call has one start, whoever got there first
    }

    private MeshRelay.Joined leaveAndReturn(MeshRelay.Joined page) {
        leave(page);
        return page;
    }

    /** Runs these on threads that start together, and returns what each gave; one that is refused fails the test. */
    private static <T> List<T> atOnce(ExecutorService pages, List<Callable<T>> actions) throws Exception {
        CyclicBarrier start = new CyclicBarrier(actions.size());
        List<Future<T>> running = new ArrayList<>();
        for (Callable<T> action : actions) {
            running.add(pages.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return action.call();
            }));
        }
        List<T> results = new ArrayList<>();
        for (Future<T> page : running) {
            results.add(page.get(30, TimeUnit.SECONDS));
        }
        return results;
    }
}
