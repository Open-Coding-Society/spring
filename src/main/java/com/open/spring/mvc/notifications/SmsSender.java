package com.open.spring.mvc.notifications;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * Sends a text message, one of two ways:
 *
 * <ol>
 *   <li><b>Twilio</b>, when {@code TWILIO_ACCOUNT_SID}, {@code TWILIO_AUTH_TOKEN} and
 *   {@code TWILIO_FROM_NUMBER} are set: one POST to Twilio's Messages API. No SDK, so no new
 *   dependency.</li>
 *   <li><b>The carrier's email gateway</b> otherwise, when the person told /login their carrier:
 *   a short email to {@code 5550123456@vtext.com}, which the carrier turns into a text. Free and
 *   needs no account, but slower and less reliable, so Twilio wins whenever it is set up.</li>
 * </ol>
 *
 * With neither, {@link #canText} is false and the page says texts aren't available for that
 * number. A text is kept under {@value #MAX_TEXT} characters so it fits one SMS segment.
 */
@Component
@Slf4j
public class SmsSender {

    static final int MAX_TEXT = 155;

    public enum Route { TWILIO, CARRIER_GATEWAY, NONE }

    private final String accountSid;
    private final String authToken;
    private final String fromNumber;
    private final NotificationEmailSender emailSender;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public SmsSender(
            @Value("${notifications.sms.twilio.account-sid:}") String accountSid,
            @Value("${notifications.sms.twilio.auth-token:}") String authToken,
            @Value("${notifications.sms.twilio.from-number:}") String fromNumber,
            NotificationEmailSender emailSender) {
        this.accountSid = accountSid == null ? "" : accountSid.trim();
        this.authToken = authToken == null ? "" : authToken.trim();
        this.fromNumber = fromNumber == null ? "" : fromNumber.trim();
        this.emailSender = emailSender;
    }

    public boolean twilioConfigured() {
        return !accountSid.isEmpty() && !authToken.isEmpty() && !fromNumber.isEmpty();
    }

    /** How a text to this person would go, given their saved carrier. */
    public Route routeFor(String carrierKey) {
        if (twilioConfigured()) {
            return Route.TWILIO;
        }
        Optional<String> gateway = SmsCarrier.fromKey(carrierKey).flatMap(SmsCarrier::gateway);
        return gateway.isPresent() ? Route.CARRIER_GATEWAY : Route.NONE;
    }

    public boolean canText(String carrierKey) {
        return routeFor(carrierKey) != Route.NONE;
    }

    /** Sends {@code text} to {@code e164}; returns whether it was handed off. Never throws. */
    public boolean send(String e164, String carrierKey, String text) {
        if (e164 == null || e164.isBlank()) {
            return false;
        }
        String shortText = fit(text);
        return switch (routeFor(carrierKey)) {
            case TWILIO -> sendWithTwilio(e164, shortText);
            case CARRIER_GATEWAY -> sendThroughGateway(e164, carrierKey, shortText);
            case NONE -> false;
        };
    }

    static String fit(String text) {
        String flat = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        return flat.length() <= MAX_TEXT ? flat : flat.substring(0, MAX_TEXT - 1) + "…";
    }

    private boolean sendWithTwilio(String to, String text) {
        String form = "To=" + URLEncoder.encode(to, StandardCharsets.UTF_8)
                + "&From=" + URLEncoder.encode(fromNumber, StandardCharsets.UTF_8)
                + "&Body=" + URLEncoder.encode(text, StandardCharsets.UTF_8);
        String credentials = Base64.getEncoder()
                .encodeToString((accountSid + ":" + authToken).getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "https://api.twilio.com/2010-04-01/Accounts/" + URLEncoder.encode(accountSid, StandardCharsets.UTF_8) + "/Messages.json"))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Basic " + credentials)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return true;
            }
            log.warn("Text message: Twilio answered HTTP {}", response.statusCode());
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Text message: Twilio could not be reached ({})", ex.getMessage());
        }
        return false;
    }

    private boolean sendThroughGateway(String e164, String carrierKey, String text) {
        Optional<String> gateway = SmsCarrier.fromKey(carrierKey).flatMap(SmsCarrier::gateway);
        if (gateway.isEmpty()) {
            return false;
        }
        // The subject shows on some phones ahead of the text, so it stays short.
        return emailSender.send(PhoneNumbers.nationalDigits(e164) + "@" + gateway.get(), "OCS", text);
    }
}
