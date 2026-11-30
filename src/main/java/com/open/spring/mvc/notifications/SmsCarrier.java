package com.open.spring.mvc.notifications;

import java.util.Arrays;
import java.util.Optional;

/**
 * US mobile carriers and their email-to-SMS gateways. When the server has no SMS provider
 * (Twilio) configured, a text goes out as a short email to {@code <number>@<gateway>}, which the
 * carrier delivers as a text. That needs to know the carrier, so /login asks for it. With Twilio
 * configured the carrier is never used.
 */
public enum SmsCarrier {
    VERIZON("verizon", "Verizon", "vtext.com"),
    ATT("att", "AT&T", "txt.att.net"),
    TMOBILE("tmobile", "T-Mobile", "tmomail.net"),
    US_CELLULAR("uscellular", "US Cellular", "email.uscc.net"),
    CRICKET("cricket", "Cricket", "sms.cricketwireless.net"),
    BOOST("boost", "Boost Mobile", "sms.myboostmobile.com"),
    METRO("metro", "Metro by T-Mobile", "mymetropcs.com"),
    MINT("mint", "Mint Mobile", "tmomail.net"),
    VISIBLE("visible", "Visible", "vtext.com"),
    GOOGLE_FI("googlefi", "Google Fi", "msg.fi.google.com"),
    OTHER("other", "Other / not sure", null);

    private final String key;
    private final String label;
    private final String gateway;

    SmsCarrier(String key, String label, String gateway) {
        this.key = key;
        this.label = label;
        this.gateway = gateway;
    }

    public String key() {
        return key;
    }

    public String label() {
        return label;
    }

    /** The gateway's domain, or empty for {@link #OTHER}, which has none. */
    public Optional<String> gateway() {
        return Optional.ofNullable(gateway);
    }

    public static Optional<SmsCarrier> fromKey(String key) {
        if (key == null) {
            return Optional.empty();
        }
        String wanted = key.trim().toLowerCase();
        return Arrays.stream(values()).filter(carrier -> carrier.key.equals(wanted)).findFirst();
    }
}
