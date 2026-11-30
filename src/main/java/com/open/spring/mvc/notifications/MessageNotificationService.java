package com.open.spring.mvc.notifications;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.push.PushNotificationService;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * Emails and texts people about chat messages they got while they weren't looking: every
 * direct message, and in a group the messages that @mention them or reply in a thread they
 * are part of (see {@link GroupMessageAlerts}). Phone push stays with PushNotificationService;
 * this adds the two channels a person can switch off with /dm's Email and Text buttons.
 *
 * For each recipient, in order:
 * <ol>
 *   <li>their {@link NotificationPreference} (or the defaults: both on);</li>
 *   <li>nothing while they've paused notifications ({@code snoozeUntil});</li>
 *   <li>an email to the address they signed in with, if email is on;</li>
 *   <li>a text to the phone they saved on /login, if texts are on and the number can be texted;</li>
 *   <li>each only if {@link NotificationThrottle} allows it: one per conversation per cooldown.</li>
 * </ol>
 *
 * Delivery runs on one background thread after the message's transaction commits, so a slow
 * mail server never slows the send, and an alert never points at a message that rolled back.
 * The email and SMS senders are beans, so tests replace them and nothing real goes out.
 */
@Service
@Slf4j
public class MessageNotificationService {

    /** Marker-only bodies that are not messages anyone needs an alert for: a pin or an unpin. */
    private static final Pattern ONLY_PIN = Pattern.compile("^\\s*\\[\\[(pin|unpin):[^\\[\\]]*\\]\\]\\s*$");
    private static final int EMAIL_SNIPPET = 400;

    /** One person to tell, read from their Person in the request thread. */
    public record Recipient(Long personId, String name, String email) {
        public static Recipient of(Person person) {
            return new Recipient(person.getId(), person.getName(), person.getEmail());
        }
    }

    /**
     * What happened. {@code headline} is the email's subject ("Ada sent you a message"),
     * {@code path} is where on Pages it happened ("/dm?dm=12"), and {@code conversation}
     * keys the throttle ("dm-12").
     */
    public record Alert(String headline, String senderName, String place, String body, String path, String conversation) {
    }

    private final NotificationPreferenceJpaRepository preferences;
    private final NotificationEmailSender emailSender;
    private final SmsSender smsSender;
    private final PushNotificationService pushNotificationService;
    private final NotificationThrottle throttle;
    private final String pagesUrl;
    private final boolean enabled;
    private final Duration emailCooldown;
    private final Duration smsCooldown;
    private Clock clock = Clock.systemUTC();
    private boolean runInline = false;
    private final ExecutorService sender = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "chat-alerts");
        thread.setDaemon(true);
        return thread;
    });

    public MessageNotificationService(
            NotificationPreferenceJpaRepository preferences,
            NotificationEmailSender emailSender,
            SmsSender smsSender,
            PushNotificationService pushNotificationService,
            @Value("${notifications.pages-url:https://pages.opencodingsociety.com}") String pagesUrl,
            @Value("${notifications.enabled:true}") boolean enabled,
            @Value("${notifications.email.cooldown-seconds:300}") long emailCooldownSeconds,
            @Value("${notifications.sms.cooldown-seconds:120}") long smsCooldownSeconds,
            @Value("${notifications.hourly-cap:20}") int hourlyCap) {
        this.preferences = preferences;
        this.emailSender = emailSender;
        this.smsSender = smsSender;
        this.pushNotificationService = pushNotificationService;
        this.pagesUrl = trimSlash(pagesUrl);
        this.enabled = enabled;
        this.emailCooldown = Duration.ofSeconds(Math.max(0, emailCooldownSeconds));
        this.smsCooldown = Duration.ofSeconds(Math.max(0, smsCooldownSeconds));
        this.throttle = new NotificationThrottle(hourlyCap);
    }

    /** Tests deliver on the calling thread at a fixed time. */
    void runInlineForTest(Clock fixed) {
        this.clock = fixed;
        this.runInline = true;
    }

    NotificationThrottle throttle() {
        return throttle;
    }

    public String pagesUrl() {
        return pagesUrl;
    }

    /** Whether this body deserves an alert at all: a pin or an unpin is a message too, but not news. */
    public static boolean worthAlerting(String body) {
        return body != null && !body.isBlank() && !ONLY_PIN.matcher(body).matches();
    }

    /**
     * Whether the person has paused notifications right now. Read in the request thread, so the
     * caller can skip a phone push too while they're paused.
     */
    public boolean isSnoozed(Long personId) {
        if (personId == null) {
            return false;
        }
        try {
            return preferences.findByPersonId(personId)
                    .map(preference -> preference.isSnoozed(clock.instant()))
                    .orElse(false);
        } catch (RuntimeException ex) {
            return false; // a failed read never blocks a message
        }
    }

    /**
     * A phone push to {@code person}, unless they've paused notifications. Whether they have is
     * read on the background thread after the current transaction commits, never inside it: a
     * failed read there could mark the message's own transaction rollback-only. Never throws.
     */
    public void pushUnlessSnoozed(Person person, String title, String body, String url, String tag) {
        if (person == null || pushNotificationService == null) {
            return;
        }
        Person target = person;
        afterCommitInBackground(() -> {
            if (!isSnoozed(target.getId())) {
                pushNotificationService.notifyPerson(target, title, body, url, tag);
            }
        });
    }

    /** Tells each recipient about {@code alert}, once the current transaction commits. Never throws. */
    public void notify(List<Recipient> recipients, Alert alert) {
        if (!enabled || recipients == null || recipients.isEmpty() || alert == null || !worthAlerting(alert.body())) {
            return;
        }
        List<Recipient> copy = List.copyOf(recipients);
        afterCommitInBackground(() -> copy.forEach(recipient -> deliverSafely(recipient, alert)));
    }

    // Runs `work` on the alerts thread once the current transaction commits, or now outside one.
    private void afterCommitInBackground(Runnable work) {
        Runnable queue = runInline ? work : () -> sender.execute(() -> {
            try {
                work.run();
            } catch (RuntimeException ex) {
                log.warn("Chat alert failed: {}", ex.getMessage());
            }
        });
        if (!runInline && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    queue.run();
                }
            });
        } else {
            queue.run();
        }
    }

    private void deliverSafely(Recipient recipient, Alert alert) {
        try {
            deliver(recipient, alert);
        } catch (RuntimeException ex) {
            log.warn("Chat alert for person {} failed: {}", recipient.personId(), ex.getMessage());
        }
    }

    void deliver(Recipient recipient, Alert alert) {
        Instant now = clock.instant();
        NotificationPreference preference = preferences.findByPersonId(recipient.personId())
                .orElseGet(() -> NotificationPreference.defaultsFor(recipient.personId()));
        if (preference.isSnoozed(now)) {
            return;
        }
        String snippet = MentionParser.plainText(alert.body());
        if (snippet.isEmpty()) {
            snippet = "(sent an attachment)";
        }
        String link = pagesUrl + alert.path();

        if (preference.isEmailEnabled() && recipient.email() != null && !recipient.email().isBlank()
                && throttle.allow(recipient.personId(), "email", alert.conversation(), emailCooldown, now)) {
            emailSender.send(recipient.email(), alert.headline(), emailBody(recipient, alert, snippet, link));
        }
        if (preference.isSmsEnabled() && preference.hasPhone() && smsSender.canText(preference.getSmsCarrier())
                && throttle.allow(recipient.personId(), "sms", alert.conversation(), smsCooldown, now)) {
            smsSender.send(preference.getPhoneNumber(), preference.getSmsCarrier(), smsText(alert, snippet, link));
        }
    }

    String emailBody(Recipient recipient, Alert alert, String snippet, String link) {
        String shortSnippet = snippet.length() <= EMAIL_SNIPPET ? snippet : snippet.substring(0, EMAIL_SNIPPET - 1) + "…";
        String greeting = recipient.name() == null || recipient.name().isBlank() ? "Hi," : "Hi " + recipient.name() + ",";
        return greeting + "\n\n"
                + alert.senderName() + " wrote" + (alert.place() == null || alert.place().isBlank() ? "" : " in " + alert.place()) + ":\n\n"
                + "    " + shortSnippet + "\n\n"
                + "Open the conversation: " + link + "\n\n"
                + "More messages in the same conversation over the next few minutes won't send another email.\n"
                + "To stop these emails, open " + pagesUrl + "/dm and turn off \"Email alerts\" at the top of the page.";
    }

    String smsText(Alert alert, String snippet, String link) {
        String head = "OCS " + alert.senderName() + ": ";
        String tail = " " + link;
        int room = SmsSender.MAX_TEXT - head.length() - tail.length();
        if (room < 12) {
            return SmsSender.fit(head + snippet); // a very long link: the words matter more
        }
        String words = snippet.length() <= room ? snippet : snippet.substring(0, room - 1) + "…";
        return head + words + tail;
    }

    private static String trimSlash(String url) {
        String value = url == null || url.isBlank() ? "https://pages.opencodingsociety.com" : url.trim();
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    @PreDestroy
    void shutdown() {
        sender.shutdown();
    }
}
