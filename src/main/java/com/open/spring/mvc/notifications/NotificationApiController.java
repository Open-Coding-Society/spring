package com.open.spring.mvc.notifications;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

import lombok.RequiredArgsConstructor;

/**
 * The chat's notification settings for the signed-in person: /dm's Email alerts and Text
 * alerts buttons, the phone number /login saves, pausing notifications, chat statuses, and a
 * test message on each channel. Every route resolves the person from the JWT, so each person
 * reads and changes only their own settings. Pages calls these from Messages'
 * notification-settings.js and Login's phone-alerts.js.
 */
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationApiController {

    /** The most people one statuses request may ask about: a big group's members. */
    static final int MAX_STATUS_LOOKUP = 200;

    private final NotificationPreferenceService preferenceService;
    private final NotificationEmailSender emailSender;
    private final SmsSender smsSender;
    private final MessageNotificationService messageNotifications;
    private final PersonJpaRepository personRepository;

    public record ChannelsRequest(Boolean emailEnabled, Boolean smsEnabled) {
    }

    public record PhoneRequest(String phone, String carrier) {
    }

    public record SnoozeRequest(Long minutes) {
    }

    public record StatusRequest(String emoji, String text, Long minutes) {
    }

    public record TestRequest(String channel) {
    }

    @GetMapping("/preferences")
    public ResponseEntity<Object> preferences(@AuthenticationPrincipal UserDetails user) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        return ResponseEntity.ok(preferenceService.describe(person));
    }

    /** Turns the Email or Text alerts on or off; either field may be left out. */
    @PutMapping("/preferences")
    public ResponseEntity<Object> setChannels(@AuthenticationPrincipal UserDetails user, @RequestBody(required = false) ChannelsRequest request) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        if (request == null || (request.emailEnabled() == null && request.smsEnabled() == null)) {
            return badRequest("Send emailEnabled, smsEnabled or both.");
        }
        preferenceService.setChannels(person, request.emailEnabled(), request.smsEnabled());
        return ResponseEntity.ok(preferenceService.describe(person));
    }

    /** The carriers /login offers, for texts sent through a carrier's email gateway. */
    @GetMapping("/carriers")
    public ResponseEntity<Object> carriers() {
        List<Map<String, String>> carriers = Arrays.stream(SmsCarrier.values())
                .map(carrier -> Map.of("key", carrier.key(), "label", carrier.label()))
                .toList();
        return ResponseEntity.ok(Map.of("carriers", carriers, "carrierNeeded", !smsSender.twilioConfigured()));
    }

    @PutMapping("/phone")
    public ResponseEntity<Object> setPhone(@AuthenticationPrincipal UserDetails user, @RequestBody(required = false) PhoneRequest request) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        if (request == null) {
            return badRequest("Send a phone number.");
        }
        try {
            preferenceService.setPhone(person, request.phone(), request.carrier());
        } catch (IllegalArgumentException ex) {
            return badRequest(ex.getMessage());
        }
        return ResponseEntity.ok(preferenceService.describe(person));
    }

    @DeleteMapping("/phone")
    public ResponseEntity<Object> clearPhone(@AuthenticationPrincipal UserDetails user) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        preferenceService.clearPhone(person);
        return ResponseEntity.ok(preferenceService.describe(person));
    }

    /** Pauses email, texts and phone push for {@code minutes} (at most a week). */
    @PutMapping("/snooze")
    public ResponseEntity<Object> snooze(@AuthenticationPrincipal UserDetails user, @RequestBody(required = false) SnoozeRequest request) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        if (request == null || request.minutes() == null) {
            return badRequest("Send minutes.");
        }
        try {
            preferenceService.snooze(person, request.minutes());
        } catch (IllegalArgumentException ex) {
            return badRequest(ex.getMessage());
        }
        return ResponseEntity.ok(preferenceService.describe(person));
    }

    @DeleteMapping("/snooze")
    public ResponseEntity<Object> resume(@AuthenticationPrincipal UserDetails user) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        preferenceService.resume(person);
        return ResponseEntity.ok(preferenceService.describe(person));
    }

    @PutMapping("/status")
    public ResponseEntity<Object> setStatus(@AuthenticationPrincipal UserDetails user, @RequestBody(required = false) StatusRequest request) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        if (request == null) {
            return badRequest("Send emoji, text or both.");
        }
        try {
            preferenceService.setStatus(person, request.emoji(), request.text(), request.minutes());
        } catch (IllegalArgumentException ex) {
            return badRequest(ex.getMessage());
        }
        return ResponseEntity.ok(preferenceService.describe(person));
    }

    @DeleteMapping("/status")
    public ResponseEntity<Object> clearStatus(@AuthenticationPrincipal UserDetails user) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        preferenceService.setStatus(person, null, null, null);
        return ResponseEntity.ok(preferenceService.describe(person));
    }

    /**
     * The statuses of the people with these uids (comma-separated), by uid: what the chat shows
     * beside a name. A status is public within the site, like a name, so any signed-in person
     * may ask; someone with no status is left out.
     */
    @GetMapping("/statuses")
    public ResponseEntity<Object> statuses(@AuthenticationPrincipal UserDetails user, @RequestParam(defaultValue = "") String uids) {
        if (currentPerson(user) == null) {
            return unauthenticated();
        }
        Set<String> wanted = new LinkedHashSet<>();
        for (String uid : uids.split(",")) {
            if (!uid.isBlank() && wanted.size() < MAX_STATUS_LOOKUP) {
                wanted.add(uid.trim());
            }
        }
        Map<String, Object> byUid = new LinkedHashMap<>();
        if (wanted.isEmpty()) {
            return ResponseEntity.ok(byUid);
        }
        Map<Long, String> uidById = new LinkedHashMap<>();
        for (String uid : wanted) {
            Person person = personRepository.findByUid(uid);
            if (person != null) {
                uidById.put(person.getId(), person.getUid());
            }
        }
        preferenceService.statusesOf(uidById.keySet()).forEach((id, status) -> byUid.put(uidById.get(id), status));
        return ResponseEntity.ok(byUid);
    }

    /**
     * Sends the caller one test email ({"channel":"email"}) or text ({"channel":"sms"}), so the
     * settings can prove the channel works. Answers 202 when it was handed off, 409 when the
     * channel can't reach them (no phone, or no way to text it), 502 when the provider refused.
     */
    @PostMapping("/test")
    public ResponseEntity<Object> test(@AuthenticationPrincipal UserDetails user, @RequestBody(required = false) TestRequest request) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        String channel = request == null || request.channel() == null ? "" : request.channel().trim().toLowerCase();
        String link = messageNotifications.pagesUrl() + "/dm";
        boolean sent;
        if ("email".equals(channel)) {
            if (person.getEmail() == null || person.getEmail().isBlank()) {
                return conflict("Your account has no email address.");
            }
            sent = emailSender.send(person.getEmail(), "Email alerts are on",
                    "Hi " + person.getName() + ",\n\nThis is a test from Open Coding Society Messages. "
                            + "You'll get an email like this when someone messages you while you're away.\n\n" + link);
        } else if ("sms".equals(channel)) {
            NotificationPreference preference = preferenceService.preferencesOf(person);
            if (!preference.hasPhone()) {
                return conflict("Add your phone number first.");
            }
            if (!smsSender.canText(preference.getSmsCarrier())) {
                return conflict("Pick your carrier so texts can reach your phone.");
            }
            sent = smsSender.send(preference.getPhoneNumber(), preference.getSmsCarrier(),
                    "OCS: text alerts are on. You'll get a text when someone messages you. " + link);
        } else {
            return badRequest("channel must be email or sms");
        }
        if (!sent) {
            return new ResponseEntity<>(Map.of("error", "The message could not be sent. Try again later."), HttpStatus.BAD_GATEWAY);
        }
        return new ResponseEntity<>(Map.of("sent", true), HttpStatus.ACCEPTED);
    }

    private Person currentPerson(UserDetails user) {
        return user == null ? null : personRepository.findByUid(user.getUsername());
    }

    private static ResponseEntity<Object> unauthenticated() {
        return new ResponseEntity<>(Map.of("error", "User not authenticated"), HttpStatus.UNAUTHORIZED);
    }

    private static ResponseEntity<Object> badRequest(String message) {
        return new ResponseEntity<>(Map.of("error", message), HttpStatus.BAD_REQUEST);
    }

    private static ResponseEntity<Object> conflict(String message) {
        return new ResponseEntity<>(Map.of("error", message), HttpStatus.CONFLICT);
    }
}
