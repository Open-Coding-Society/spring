package com.open.spring.mvc.calls;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface CallRoomJpaRepository extends JpaRepository<CallRoomEntity, Long> {

    /** The room of a group, DM or course; there is at most one. */
    Optional<CallRoomEntity> findByContextTypeAndContextKey(CallContextType contextType, String contextKey);

    /** The room with this name (a UUID): its group on Galène is <calls.galene.group>/<name>. */
    Optional<CallRoomEntity> findByRoomName(String roomName);

    List<CallRoomEntity> findByState(CallState state);

    /**
     * Turns the room LIVE: 1 when this started the call, 0 when it was LIVE already, so of two people
     * joining at once only one starts it. One UPDATE, so on SQLite it waits for someone else's write
     * (CallAttendanceJpaRepository.close).
     */
    @Modifying
    @Transactional
    @Query("UPDATE CallRoomEntity r SET r.state = com.open.spring.mvc.calls.CallState.LIVE, r.startedAt = :at,"
            + " r.endedAt = NULL WHERE r.id = :id AND r.state <> com.open.spring.mvc.calls.CallState.LIVE")
    int markLive(@Param("id") Long id, @Param("at") Instant at);

    /** Turns the room IDLE, in one UPDATE as markLive does: 1 when this ended the call, 0 when it had ended already. */
    @Modifying
    @Transactional
    @Query("UPDATE CallRoomEntity r SET r.state = com.open.spring.mvc.calls.CallState.IDLE, r.endedAt = :at"
            + " WHERE r.id = :id AND r.state = com.open.spring.mvc.calls.CallState.LIVE")
    int markIdle(@Param("id") Long id, @Param("at") Instant at);
}
