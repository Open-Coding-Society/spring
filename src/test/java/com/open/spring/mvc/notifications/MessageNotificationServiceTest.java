package com.open.spring.mvc.notifications;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.push.PushNotificationService;

/**
 * Who gets an email or a text for a chat message, with stand-ins for the mail and SMS senders
 * and for the preferences table: no Spring context, nothing really sent.
 */
class MessageNotificationServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-29T18:00:00Z");

    private final Map<Long, NotificationPreference> rows = new HashMap<>();
    private final List<String> emails = new ArrayList<>();
    private final List<String> texts = new ArrayList<>();
    private final List<Long> pushes = new ArrayList<>();
    private MessageNotificationService service;

    @BeforeEach
    void setUp() {
        NotificationPreferenceJpaRepository repository = (NotificationPreferenceJpaRepository) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] { NotificationPreferenceJpaRepository.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "findByPersonId" -> Optional.ofNullable(rows.get((Long) args[0]));
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        NotificationEmailSender email = new NotificationEmailSender() {
            @Override
            public boolean send(String to, String subject, String body) {
                emails.add(to + "|" + subject + "|" + body);
                return true;
            }
        };
        SmsSender sms = new SmsSender("", "", "", email) {
            @Override
            public boolean send(String e164, String carrierKey, String text) {
                texts.add(e164 + "|" + text);
                return true;
            }
        };
        PushNotificationService push = new PushNotificationService(null, new ObjectMapper(), "", "", "") {
            @Override
            public void notifyPerson(Person person, String title, String body, String url, String tag) {
                pushes.add(person.getId());
            }
        };
        service = new MessageNotificationService(repository, email, sms, push, "https://pages.example.org/", true, 300, 120, 20);
        service.runInlineForTest(Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static MessageNotificationService.Recipient ada() {
        return new MessageNotificationService.Recipient(1L, "Ada", "ada@example.org");
    }

    private static MessageNotificationService.Alert dm(String body) {
        return new MessageNotificationService.Alert("Grace sent you a message", "Grace", "", body, "/dm?dm=7", "dm-7");
    }

    private NotificationPreference phoneOn(String carrier) {
        NotificationPreference row = NotificationPreference.defaultsFor(1L);
        row.setPhoneNumber("+18585550123");
        row.setSmsCarrier(carrier);
        rows.put(1L, row);
        return row;
    }

    @Test
    void someoneWhoChangedNothingGetsAnEmailButNoTextWithoutAPhone() {
        service.notify(List.of(ada()), dm("<b>lunch?</b>"));
        assertEquals(1, emails.size());
        assertTrue(emails.get(0).startsWith("ada@example.org|Grace sent you a message|"));
        assertTrue(emails.get(0).contains("lunch?"), "the email quotes the message as text");
        assertFalse(emails.get(0).contains("<b>"));
        assertTrue(emails.get(0).contains("https://pages.example.org/dm?dm=7"));
        assertTrue(texts.isEmpty());
    }

    @Test
    void aSavedPhoneWithACarrierGetsAShortTextWithTheLink() {
        phoneOn("verizon");
        service.notify(List.of(ada()), dm("are you coming to the meeting after school today? we need to plan the demo"));
        assertEquals(1, texts.size());
        String text = texts.get(0);
        assertTrue(text.startsWith("+18585550123|OCS Grace: "));
        assertTrue(text.endsWith(" https://pages.example.org/dm?dm=7"));
        assertTrue(text.length() - "+18585550123|".length() <= SmsSender.MAX_TEXT);
    }

    @Test
    void aPhoneWhoseCarrierIsUnknownCannotBeTextedWithoutTwilio() {
        phoneOn("other");
        service.notify(List.of(ada()), dm("hi"));
        assertTrue(texts.isEmpty());
        assertEquals(1, emails.size());
    }

    @Test
    void eachSwitchTurnsItsOwnChannelOff() {
        NotificationPreference row = phoneOn("att");
        row.setEmailEnabled(false);
        service.notify(List.of(ada()), dm("hi"));
        assertTrue(emails.isEmpty());
        assertEquals(1, texts.size());

        service.throttle().reset();
        texts.clear();
        row.setEmailEnabled(true);
        row.setSmsEnabled(false);
        service.notify(List.of(ada()), dm("hi again"));
        assertEquals(1, emails.size());
        assertTrue(texts.isEmpty());
    }

    @Test
    void pausedNotificationsSendNothing() {
        NotificationPreference row = phoneOn("tmobile");
        row.setSnoozeUntil(NOW.plusSeconds(3600));
        service.notify(List.of(ada()), dm("hi"));
        assertTrue(emails.isEmpty());
        assertTrue(texts.isEmpty());
        assertTrue(service.isSnoozed(1L));
        row.setSnoozeUntil(NOW.minusSeconds(1));
        assertFalse(service.isSnoozed(1L));
    }

    @Test
    void aBurstOfMessagesIsOneEmail() {
        for (int i = 0; i < 5; i++) {
            service.notify(List.of(ada()), dm("message " + i));
        }
        assertEquals(1, emails.size());
    }

    @Test
    void aPinIsNotNews() {
        service.notify(List.of(ada()), dm("[[pin:42]]"));
        assertTrue(emails.isEmpty());
        assertFalse(MessageNotificationService.worthAlerting("[[unpin:42]]"));
        assertTrue(MessageNotificationService.worthAlerting("[[reply:42|Ada|hi]] yes"));
    }

    @Test
    void aPausedPersonGetsNoPhonePushEither() {
        Person ada = new Person();
        ReflectionTestUtils.setField(ada, "id", 1L);
        service.pushUnlessSnoozed(ada, "Grace", "hi", "/dm?dm=7", "dm-7");
        assertEquals(List.of(1L), pushes);
        phoneOn("att").setSnoozeUntil(NOW.plusSeconds(60));
        service.pushUnlessSnoozed(ada, "Grace", "hi again", "/dm?dm=7", "dm-7");
        assertEquals(List.of(1L), pushes);
    }
}
