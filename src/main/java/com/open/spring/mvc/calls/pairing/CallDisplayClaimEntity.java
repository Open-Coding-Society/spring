package com.open.spring.mvc.calls.pairing;

import java.time.Instant;

import com.open.spring.mvc.calls.CallContextType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One TV's pairing: made when the TV asks for a code (waiting), filled in when a teacher types the code
 * (paired with a group's or course's room until expiresAt), ended early by an unpair (revokedAt). Only
 * the hashes of the code and the key are kept. The table comes from CallDisplayClaimTableInitializer
 * (ddl-auto=none); the night's clean-up deletes finished rows.
 */
@Entity
@Table(name = "call_display_claim")
@Getter
@Setter
@NoArgsConstructor
public class CallDisplayClaimEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 64, nullable = false)
    private String codeHash;

    /** The hash of the TV's key; two TVs never share one. */
    @Column(length = 64, nullable = false, unique = true)
    private String secretHash;

    @Column(nullable = false)
    private Instant codeExpiresAt;

    @Column(length = 255)
    private String claimedByUid;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private CallContextType contextType;

    @Column(length = 64)
    private String contextKey;

    /** What the teacher calls the screen ("Room 210 TV"); null shows the room's name. */
    @Column(length = 60)
    private String name;

    private Instant claimedAt;

    private Instant expiresAt;

    private Instant revokedAt;

    @Column(nullable = false)
    private Instant createdAt;

    /** A TV that just asked for a code, which nobody has typed yet. */
    public static CallDisplayClaimEntity waiting(String codeHash, String secretHash, Instant now, Instant codeExpiresAt) {
        CallDisplayClaimEntity claim = new CallDisplayClaimEntity();
        claim.codeHash = codeHash;
        claim.secretHash = secretHash;
        claim.createdAt = now;
        claim.codeExpiresAt = codeExpiresAt;
        return claim;
    }

    /** Still showing its code, and the code can still be typed. */
    public boolean isWaiting(Instant now) {
        return claimedAt == null && codeExpiresAt.isAfter(now);
    }

    /** Paired with a room, not unpaired, and not yet over. */
    public boolean isPaired(Instant now) {
        return claimedAt != null && revokedAt == null && expiresAt != null && expiresAt.isAfter(now);
    }
}
