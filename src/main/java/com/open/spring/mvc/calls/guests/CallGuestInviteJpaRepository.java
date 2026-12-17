package com.open.spring.mvc.calls.guests;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface CallGuestInviteJpaRepository extends JpaRepository<CallGuestInviteEntity, Long> {

    Optional<CallGuestInviteEntity> findByTokenHash(String tokenHash);

    /** A room's invites still to come or under way, soonest first. */
    List<CallGuestInviteEntity> findByRoomIdAndRevokedAtIsNullAndEndsAtAfterOrderByStartsAtAsc(Long roomId, Instant now);

    /** Invites over or revoked before the cut-off, which nothing needs any more. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("DELETE FROM CallGuestInviteEntity i WHERE i.endsAt < :cutoff OR i.revokedAt < :cutoff")
    int deleteFinishedBefore(@Param("cutoff") Instant cutoff);
}
