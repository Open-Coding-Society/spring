package com.open.spring.mvc.calls.guests;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface CallGuestCodeJpaRepository extends JpaRepository<CallGuestCodeEntity, Long> {

    Optional<CallGuestCodeEntity> findByCodeHash(String codeHash);

    /** A moderator's codes still open, newest first. */
    List<CallGuestCodeEntity> findByCreatedByUidAndRevokedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(String uid, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("DELETE FROM CallGuestCodeEntity c WHERE c.expiresAt < :cutoff OR c.revokedAt < :cutoff")
    int deleteFinishedBefore(@Param("cutoff") Instant cutoff);
}
