package com.open.spring.mvc.calls.guests;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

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
 * One Silent Demo Night door code: the event it is for, the booth rooms it opens, who made it and attested
 * that releases are on file, and when it stops. Only the SHA-256 of the code is kept. The table comes from
 * CallGuestCodeTableInitializer (ddl-auto=none).
 */
@Entity
@Table(name = "call_guest_code")
@Getter
@Setter
@NoArgsConstructor
public class CallGuestCodeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 64, nullable = false, unique = true)
    private String codeHash;

    @Column(length = 80, nullable = false)
    private String eventSlug;

    /** The booth rooms' ids, comma-separated. */
    @Column(length = 255, nullable = false)
    private String roomIds;

    @Column(length = 255, nullable = false)
    private String createdByUid;

    /** When the moderator ticked "media releases are on file" for everyone at these booths. */
    @Column(nullable = false)
    private Instant attestedAt;

    @Column(nullable = false)
    private Instant expiresAt;

    private Instant revokedAt;

    @Column(nullable = false)
    private Instant createdAt;

    public boolean isOpen(Instant now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }

    public List<Long> rooms() {
        return Arrays.stream(roomIds.split(",")).filter(id -> !id.isBlank()).map(Long::valueOf).toList();
    }

    public void setRooms(List<Long> ids) {
        this.roomIds = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }
}
