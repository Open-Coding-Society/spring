package com.open.spring.mvc.notifications;

import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.person.Email.Email;

import lombok.extern.slf4j.Slf4j;

/**
 * Sends one plain-text email, through the site's existing {@link Email} helper: SMTP first
 * (EMAIL_USERNAME / EMAIL_PASSWORD, or spring.mail.*), and FormSubmit when SMTP can't deliver,
 * the way the rest of Spring's mail goes. A bean of its own so tests can stand in for it and no
 * test ever sends real mail.
 */
@Component
@Slf4j
public class NotificationEmailSender {

    /** Returns whether the email was handed to a mail service. Never throws. */
    public boolean send(String to, String subject, String body) {
        if (to == null || to.isBlank()) {
            return false;
        }
        try {
            Map<String, String> results = Email.sendEmailViaSmtp(List.of(to.trim()), subject, body);
            if ("sent".equals(results.get(to.trim()))) {
                return true;
            }
        } catch (RuntimeException ex) {
            log.info("Notification email: SMTP unavailable ({}), trying FormSubmit", ex.getMessage());
        }
        try {
            Email.sendEmail(to.trim(), subject, body);
            return true;
        } catch (RuntimeException ex) {
            log.warn("Notification email could not be sent: {}", ex.getMessage());
            return false;
        }
    }
}
