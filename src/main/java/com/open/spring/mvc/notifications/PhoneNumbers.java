package com.open.spring.mvc.notifications;

import java.util.Optional;

/**
 * Reads the phone number someone types on /login into E.164 ({@code +18585550123}), the form
 * Twilio and the carrier gateways need. Pure, so it is tested on its own.
 *
 * A ten-digit number is taken as North American (+1), since the site's students are in the US;
 * eleven digits starting with 1 are the same number with its country code. Anything written
 * with a leading + keeps its own country code. Spaces, dots, dashes and brackets are ignored.
 */
public final class PhoneNumbers {

    private static final int MIN_DIGITS = 10;
    private static final int MAX_DIGITS = 15; // E.164's longest

    private PhoneNumbers() {
    }

    /** The number in E.164, or empty when it isn't one. */
    public static Optional<String> normalize(String typed) {
        if (typed == null) {
            return Optional.empty();
        }
        String trimmed = typed.trim();
        if (trimmed.isEmpty() || !trimmed.matches("[+0-9 ().\\-]+")) {
            return Optional.empty();
        }
        boolean international = trimmed.startsWith("+");
        String digits = trimmed.replaceAll("[^0-9]", "");
        if (!international) {
            if (digits.length() == 10) {
                digits = "1" + digits;
            } else if (!(digits.length() == 11 && digits.startsWith("1"))) {
                return Optional.empty();
            }
        }
        if (digits.length() < MIN_DIGITS || digits.length() > MAX_DIGITS || digits.startsWith("0")) {
            return Optional.empty();
        }
        // A North American number's area code and exchange never start with 0 or 1.
        if (digits.startsWith("1") && digits.length() == 11
                && (digits.charAt(1) < '2' || digits.charAt(4) < '2')) {
            return Optional.empty();
        }
        return Optional.of("+" + digits);
    }

    /** The digits a carrier's email gateway takes: the national number, without the +1. */
    public static String nationalDigits(String e164) {
        String digits = e164 == null ? "" : e164.replaceAll("[^0-9]", "");
        return digits.length() == 11 && digits.startsWith("1") ? digits.substring(1) : digits;
    }

    /** What the page shows of a saved number: only its last four digits, "•••• 0123". */
    public static String masked(String e164) {
        String digits = e164 == null ? "" : e164.replaceAll("[^0-9]", "");
        if (digits.length() < 4) {
            return "";
        }
        return "•••• " + digits.substring(digits.length() - 4);
    }
}
