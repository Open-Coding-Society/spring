package com.open.spring.mvc.calls.guests;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

/**
 * The secrets guests carry: an invite link's token and a guest key (32 random bytes, URL-safe), and a
 * door code people type (eight letters and digits with none that look alike: no I, L, O, 0 or 1). Only
 * their SHA-256 (CallKeys.hash) is ever stored, and none of them is ever logged.
 */
public final class CallGuestKeys {

    static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    static final int CODE_LENGTH = 8;

    private static final SecureRandom RANDOM = new SecureRandom();

    private CallGuestKeys() {
    }

    /** A token or key: 256 random bits, 43 URL-safe characters. */
    public static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** A door code to show on the TV and type on a phone. */
    public static String doorCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return code.toString();
    }

    /** A typed code as it was made: upper case, with spaces and dashes left out. */
    public static String normalizeCode(String typed) {
        return typed == null ? "" : typed.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }
}
