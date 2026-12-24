package com.open.spring.mvc.calls;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface CallAttendanceJpaRepository extends JpaRepository<CallAttendanceEntity, Long> {

    /** This person's open row in a room, if they are in it. */
    Optional<CallAttendanceEntity> findFirstByCallRoomIdAndIdentityAndLeftAtIsNull(Long callRoomId, String identity);

    List<CallAttendanceEntity> findByCallRoomIdAndLeftAtIsNull(Long callRoomId);

    /**
     * The rows of a call that has ended, first to join first: everyone who left at or after it
     * started. Ending a call closes every row (CallAttendanceService.roomFinished), and an earlier
     * call's rows all closed before this one started.
     */
    List<CallAttendanceEntity> findByCallRoomIdAndLeftAtGreaterThanEqualOrderByJoinedAtAsc(Long callRoomId, Instant since);

    /**
     * Closes this person's open row in a room. One UPDATE, so on SQLite it waits for someone else's
     * write; reading the row and then saving it would fail at once with SQLITE_BUSY.
     */
    @Modifying
    @Transactional
    @Query("UPDATE CallAttendanceEntity a SET a.leftAt = :at"
            + " WHERE a.callRoomId = :callRoomId AND a.identity = :identity AND a.leftAt IS NULL")
    int close(@Param("callRoomId") Long callRoomId, @Param("identity") String identity, @Param("at") Instant at);

    /** Closes every open row in a room, in one UPDATE as close does. */
    @Modifying
    @Transactional
    @Query("UPDATE CallAttendanceEntity a SET a.leftAt = :at WHERE a.callRoomId = :callRoomId AND a.leftAt IS NULL")
    int closeAll(@Param("callRoomId") Long callRoomId, @Param("at") Instant at);

    @Modifying
    @Transactional
    @Query("DELETE FROM CallAttendanceEntity a WHERE a.joinedAt < :cutoff")
    int deleteJoinedBefore(@Param("cutoff") Instant cutoff);
}
