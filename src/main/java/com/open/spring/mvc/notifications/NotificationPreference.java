package com.open.spring.mvc.notifications;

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
 * How one person wants to hear about new chat messages when they aren't looking at /dm:
 * an email to the address they signed in with, a text to the phone they gave on /login,
 * and for how long both are snoozed. It also holds their chat status ("In class"), since
 * that is the other per-person chat setting and lives exactly as long.
 *
 * One row per person, made the first time they change anything. A person with no row gets
 * {@link #defaultsFor(Long)}: email on, texts on (which do nothing until a phone is saved).
 *
 * The person is a plain id rather than a {@code @ManyToOne}: the sender thread reads these
 * rows without a Person in hand, and the table's foreign key deletes the row with the person.
 */
@Entity
@Table(name = "notification_preference")
@Getter
@Setter
@NoArgsConstructor
public class NotificationPreference {

    public static final int MAX_PHONE = 20;
    public static final int MAX_STATUS_TEXT = 100;
    public static final int MAX_STATUS_EMOJI = 16;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "person_id", nullable = false, unique = true)
    private Long personId;

    /** E.164, such as +18585550123 (see {@link PhoneNumbers#normalize}), or null. */
    @Column(name = "phone_number", length = MAX_PHONE)
    private String phoneNumber;

    /** A {@link SmsCarrier} name, used only when no SMS provider is configured. */
    @Column(name = "sms_carrier", length = 32)
    private String smsCarrier;

    @Column(name = "email_enabled", nullable = false)
    private boolean emailEnabled = true;

    @Column(name = "sms_enabled", nullable = false)
    private boolean smsEnabled = true;

    /** Until this moment no email or text goes out (Slack's "Pause notifications"). */
    @Column(name = "snooze_until")
    private Instant snoozeUntil;

    @Column(name = "status_emoji", length = MAX_STATUS_EMOJI)
    private String statusEmoji;

    @Column(name = "status_text", length = MAX_STATUS_TEXT)
    private String statusText;

    /** When the status clears itself, or null to keep it until it is cleared. */
    @Column(name = "status_expires_at")
    private Instant statusExpiresAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    public static NotificationPreference defaultsFor(Long personId) {
        NotificationPreference preference = new NotificationPreference();
        preference.setPersonId(personId);
        return preference;
    }

    public boolean isSnoozed(Instant now) {
        return snoozeUntil != null && snoozeUntil.isAfter(now);
    }

    public boolean hasPhone() {
        return phoneNumber != null && !phoneNumber.isBlank();
    }

    /** Whether the status shows at {@code now}: it has words or an emoji and hasn't expired. */
    public boolean hasStatus(Instant now) {
        boolean hasWords = (statusText != null && !statusText.isBlank()) || (statusEmoji != null && !statusEmoji.isBlank());
        return hasWords && (statusExpiresAt == null || statusExpiresAt.isAfter(now));
    }
}
