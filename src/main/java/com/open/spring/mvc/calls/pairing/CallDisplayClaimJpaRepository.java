package com.open.spring.mvc.calls.pairing;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.open.spring.mvc.calls.CallContextType;

public interface CallDisplayClaimJpaRepository extends JpaRepository<CallDisplayClaimEntity, Long> {

    Optional<CallDisplayClaimEntity> findBySecretHash(String secretHash);

    List<CallDisplayClaimEntity> findByCodeHashAndClaimedAtIsNullAndCodeExpiresAtAfter(String codeHash, Instant now);

    long countByClaimedAtIsNullAndCodeExpiresAtAfter(Instant now);

    /** A teacher's screens still paired, newest first. */
    List<CallDisplayClaimEntity> findByClaimedByUidAndClaimedAtIsNotNullAndRevokedAtIsNullAndExpiresAtAfterOrderByClaimedAtDesc(
            String claimedByUid, Instant now);

    /** Every screen still paired, newest first. */
    List<CallDisplayClaimEntity> findByClaimedAtIsNotNullAndRevokedAtIsNullAndExpiresAtAfterOrderByClaimedAtDesc(Instant now);

    /**
     * Pairs a waiting TV in one statement: 1, or 0 when its code was already typed or ran out, so two
     * teachers typing one code can't both pair it.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("UPDATE CallDisplayClaimEntity c SET c.claimedByUid = :uid, c.contextType = :type, c.contextKey = :key, "
            + "c.name = :name, c.claimedAt = :now, c.expiresAt = :until "
            + "WHERE c.id = :id AND c.claimedAt IS NULL AND c.codeExpiresAt > :now")
    int pair(@Param("id") long id, @Param("uid") String uid, @Param("type") CallContextType type,
            @Param("key") String key, @Param("name") String name, @Param("now") Instant now, @Param("until") Instant until);

    /** The night's clean-up: unpaired or ended pairings, and codes nobody typed. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("DELETE FROM CallDisplayClaimEntity c WHERE c.revokedAt < :cutoff OR c.expiresAt < :cutoff "
            + "OR (c.claimedAt IS NULL AND c.codeExpiresAt < :cutoff)")
    int deleteFinishedBefore(@Param("cutoff") Instant cutoff);
}
