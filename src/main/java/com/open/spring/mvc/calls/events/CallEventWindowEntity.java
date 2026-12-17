package com.open.spring.mvc.calls.events;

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
 * An event's times on its room: one row per event page per room (unique call_room_id and source_key), saved
 * when a moderator opens the event page (Pages' js/event-windows.js). The table comes from
 * CallEventWindowTableInitializer (ddl-auto=none); windows that ended more than 30 days ago are deleted the
 * next time one is saved on the room.
 */
@Entity
@Table(name = "call_event_window")
@Getter
@Setter
@NoArgsConstructor
public class CallEventWindowEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long callRoomId;

    /** The event page's permalink, such as /events/capstone-demo-day/. */
    @Column(length = 200, nullable = false)
    private String sourceKey;

    @Column(length = 200, nullable = false)
    private String title;

    @Column(nullable = false)
    private Instant startsAt;

    @Column(nullable = false)
    private Instant endsAt;

    /** The event's time zone, which decides the window's day. */
    @Column(length = 64, nullable = false)
    private String timezone;

    /** The moderator who saved it last. */
    @Column(length = 255)
    private String createdByUid;

    @Column(nullable = false)
    private Instant updatedAt;
}
