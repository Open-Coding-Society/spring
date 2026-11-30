package com.open.spring.mvc.notifications;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.open.spring.mvc.person.Person;

import lombok.RequiredArgsConstructor;

/**
 * Reads and changes one person's {@link NotificationPreference}: the Email and Text switches,
 * the phone number from /login, pausing notifications, and their chat status. The controller
 * passes the signed-in Person, so nobody changes anyone else's row.
 */
@Service
@RequiredArgsConstructor
public class NotificationPreferenceService {

    /** The longest a pause or a status lasts: a week. */
    public static final Duration LONGEST = Duration.ofDays(7);

    private final NotificationPreferenceJpaRepository repository;
    private final SmsSender smsSender;
    private Clock clock = Clock.systemUTC();

    void useClockForTest(Clock fixed) {
        this.clock = fixed;
    }

    /** Someone's status as the chat shows it beside their name. */
    public record Status(String emoji, String text, String expiresAt) {
    }

    /** The person's settings, or the defaults when they have changed nothing yet. Never saved here. */
    @Transactional(readOnly = true)
    public NotificationPreference preferencesOf(Person person) {
        return repository.findByPersonId(person.getId()).orElseGet(() -> NotificationPreference.defaultsFor(person.getId()));
    }

    /** What /api/notifications/preferences answers: the settings, plus what this server can send. */
    @Transactional(readOnly = true)
    public Map<String, Object> describe(Person person) {
        NotificationPreference preference = preferencesOf(person);
        Instant now = clock.instant();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("emailEnabled", preference.isEmailEnabled());
        view.put("smsEnabled", preference.isSmsEnabled());
        view.put("email", person.getEmail() == null ? "" : person.getEmail());
        view.put("hasPhone", preference.hasPhone());
        view.put("phone", PhoneNumbers.masked(preference.getPhoneNumber()));
        view.put("carrier", preference.getSmsCarrier() == null ? "" : preference.getSmsCarrier());
        // Whether a text would actually reach this phone: Twilio, or a carrier with a gateway.
        view.put("canText", preference.hasPhone() && smsSender.canText(preference.getSmsCarrier()));
        view.put("smsProvider", smsSender.twilioConfigured() ? "twilio" : "carrier");
        view.put("snoozeUntil", preference.isSnoozed(now) ? preference.getSnoozeUntil().toString() : null);
        view.put("status", statusOf(preference, now).orElse(null));
        return view;
    }

    @Transactional
    public NotificationPreference setChannels(Person person, Boolean emailEnabled, Boolean smsEnabled) {
        NotificationPreference preference = editable(person);
        if (emailEnabled != null) {
            preference.setEmailEnabled(emailEnabled);
        }
        if (smsEnabled != null) {
            preference.setSmsEnabled(smsEnabled);
        }
        return save(preference);
    }

    /**
     * Saves the phone texts go to. Throws {@link IllegalArgumentException} for a number that
     * isn't one, or a carrier that isn't on the list. Saving a phone turns texts on: giving your
     * number on /login is asking for them.
     */
    @Transactional(noRollbackFor = IllegalArgumentException.class)
    public NotificationPreference setPhone(Person person, String phone, String carrier) {
        String number = PhoneNumbers.normalize(phone)
                .orElseThrow(() -> new IllegalArgumentException("That doesn't look like a phone number. Try 858-555-0123."));
        String carrierKey = null;
        if (carrier != null && !carrier.isBlank()) {
            carrierKey = SmsCarrier.fromKey(carrier)
                    .orElseThrow(() -> new IllegalArgumentException("Pick your carrier from the list."))
                    .key();
        }
        NotificationPreference preference = editable(person);
        preference.setPhoneNumber(number);
        preference.setSmsCarrier(carrierKey);
        preference.setSmsEnabled(true);
        return save(preference);
    }

    @Transactional
    public NotificationPreference clearPhone(Person person) {
        NotificationPreference preference = editable(person);
        preference.setPhoneNumber(null);
        preference.setSmsCarrier(null);
        return save(preference);
    }

    /** Pauses email and texts (and phone push) for {@code minutes}, at most a week. */
    @Transactional(noRollbackFor = IllegalArgumentException.class)
    public NotificationPreference snooze(Person person, long minutes) {
        if (minutes <= 0) {
            throw new IllegalArgumentException("minutes must be more than 0");
        }
        Duration length = Duration.ofMinutes(minutes);
        NotificationPreference preference = editable(person);
        preference.setSnoozeUntil(clock.instant().plus(length.compareTo(LONGEST) > 0 ? LONGEST : length));
        return save(preference);
    }

    @Transactional
    public NotificationPreference resume(Person person) {
        NotificationPreference preference = editable(person);
        preference.setSnoozeUntil(null);
        return save(preference);
    }

    /**
     * Sets the status shown beside the person's name. {@code minutes} null or 0 keeps it until
     * it is cleared. Blank emoji and text clear it.
     */
    @Transactional(noRollbackFor = IllegalArgumentException.class)
    public NotificationPreference setStatus(Person person, String emoji, String text, Long minutes) {
        String cleanEmoji = emoji == null ? "" : emoji.strip();
        String cleanText = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        if (cleanEmoji.length() > NotificationPreference.MAX_STATUS_EMOJI) {
            throw new IllegalArgumentException("Use one emoji for your status.");
        }
        if (cleanText.length() > NotificationPreference.MAX_STATUS_TEXT) {
            throw new IllegalArgumentException("Keep your status under " + NotificationPreference.MAX_STATUS_TEXT + " characters.");
        }
        NotificationPreference preference = editable(person);
        preference.setStatusEmoji(cleanEmoji.isEmpty() ? null : cleanEmoji);
        preference.setStatusText(cleanText.isEmpty() ? null : cleanText);
        Instant expires = null;
        if (minutes != null && minutes > 0) {
            Duration length = Duration.ofMinutes(minutes);
            expires = clock.instant().plus(length.compareTo(LONGEST) > 0 ? LONGEST : length);
        }
        preference.setStatusExpiresAt(cleanEmoji.isEmpty() && cleanText.isEmpty() ? null : expires);
        return save(preference);
    }

    /** The statuses of these people that show right now, by person id. Someone with none is absent. */
    @Transactional(readOnly = true)
    public Map<Long, Status> statusesOf(Collection<Long> personIds) {
        Map<Long, Status> statuses = new LinkedHashMap<>();
        if (personIds == null || personIds.isEmpty()) {
            return statuses;
        }
        Instant now = clock.instant();
        List<NotificationPreference> rows = repository.findByPersonIdIn(personIds);
        for (NotificationPreference row : rows) {
            statusOf(row, now).ifPresent(status -> statuses.put(row.getPersonId(), status));
        }
        return statuses;
    }

    private static Optional<Status> statusOf(NotificationPreference preference, Instant now) {
        if (!preference.hasStatus(now)) {
            return Optional.empty();
        }
        return Optional.of(new Status(
                preference.getStatusEmoji() == null ? "" : preference.getStatusEmoji(),
                preference.getStatusText() == null ? "" : preference.getStatusText(),
                preference.getStatusExpiresAt() == null ? null : preference.getStatusExpiresAt().toString()));
    }

    private NotificationPreference editable(Person person) {
        return repository.findByPersonId(person.getId()).orElseGet(() -> NotificationPreference.defaultsFor(person.getId()));
    }

    private NotificationPreference save(NotificationPreference preference) {
        preference.setUpdatedAt(clock.instant());
        return repository.save(preference);
    }
}
