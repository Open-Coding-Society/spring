package com.open.spring.mvc.savedmessages;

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
 * A message someone saved for later from /dm (Slack's "Save for later"): which chat it is in,
 * its id there, and a short copy of what it said so the Saved list reads without opening every
 * chat. Only its owner ever sees the row. DM ids are numbers and group message ids are UUIDs,
 * so both are kept as text, as message_reaction does.
 */
@Entity
@Table(name = "saved_message")
@Getter
@Setter
@NoArgsConstructor
public class SavedMessage {

    public static final int MAX_EXCERPT = 300;
    public static final int MAX_NAME = 120;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "person_id", nullable = false)
    private Long personId;

    /** "dm" or "group". */
    @Column(name = "chat_type", length = 8, nullable = false)
    private String chatType;

    @Column(name = "chat_id", nullable = false)
    private Long chatId;

    @Column(name = "message_id", length = 64, nullable = false)
    private String messageId;

    @Column(name = "excerpt", length = MAX_EXCERPT)
    private String excerpt;

    @Column(name = "sender_name", length = MAX_NAME)
    private String senderName;

    /** The chat's name when it was saved: a group's name, or a DM's people. */
    @Column(name = "chat_name", length = MAX_NAME)
    private String chatName;

    @Column(name = "saved_at")
    private Instant savedAt;
}
