package com.open.spring.mvc.calls.events;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

/** The call_event_window table: a room's event windows. */
public interface CallEventWindowJpaRepository extends JpaRepository<CallEventWindowEntity, Long> {

    List<CallEventWindowEntity> findByCallRoomIdOrderByStartsAtAsc(Long callRoomId);

    Optional<CallEventWindowEntity> findByCallRoomIdAndSourceKey(Long callRoomId, String sourceKey);

    Optional<CallEventWindowEntity> findByIdAndCallRoomId(Long id, Long callRoomId);

    @Transactional
    void deleteByCallRoomIdAndEndsAtBefore(Long callRoomId, Instant before);
}
