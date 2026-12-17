package com.open.spring.mvc.calls.guests;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One guest speaker's invite to one call room, from startsAt until endsAt. Only the SHA-256 of the link's
 * token is kept (CallKeys.hash), so the table alone can't open the call. A moderator ends it early with a
 * revoke. The table comes from CallGuestInviteTableInitializer (ddl-auto=none).
 */
@Entity
@Table(name = "call_guest_invite")
@Getter
@Setter
@NoArgsConstructor
public class CallGuestInviteEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long roomId;

    @Column(length = 64, nullable = false, unique = true)
    private String tokenHash;

    @Column(length = 60, nullable = false)
    private String guestName;

    @Column(length = 80)
    private String organization;

    @Column(nullable = false)
    private Instant startsAt;

    @Column(nullable = false)
    private Instant endsAt;

    /** The moderator who invited them and ticked the releases box. */
    @Column(length = 255, nullable = false)
    private String createdByUid;

    /** The first time the guest joined. */
    private Instant usedAt;

    private Instant revokedAt;

    @Column(nullable = false)
    private Instant createdAt;

    /** Usable now: not revoked and not over. */
    public boolean isOpen(Instant now) {
        return revokedAt == null && endsAt.isAfter(now);
    }

    /** "Dr. Rao (UCSD)", or just the name. */
    public String label() {
        return organization == null || organization.isEmpty() ? guestName : guestName + " (" + organization + ")";
    }
}
