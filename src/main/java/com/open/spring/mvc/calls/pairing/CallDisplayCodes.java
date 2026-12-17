package com.open.spring.mvc.calls.pairing;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The code a TV shows and the key it keeps. Neither is stored: the table keeps CallKeys.hash of each.
 * The code is short enough to type from across a room; the key is 32 random bytes the TV sends as a
 * Bearer header and never puts in a URL.
 */
public final class CallDisplayCodes {

    /** No 0, 1, I, L or O, so a code read off a wall is never one character taken for another. */
    public static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    public static final int LENGTH = 6;

    private static final int KEY_BYTES = 32;
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{43}");

    private CallDisplayCodes() {
    }

    public static String newCode(SecureRandom random) {
        StringBuilder code = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }

    /** 32 random bytes, base64url without padding: 43 characters. */
    public static String newKey(SecureRandom random) {
        byte[] bytes = new byte[KEY_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Whether this could be a key at all, checked before anything is looked up. */
    public static boolean looksLikeAKey(String key) {
        return key != null && KEY.matcher(key).matches();
    }

    /** The code as a teacher may type it (any case, with spaces or a dash), or empty when it can't be one. */
    public static Optional<String> normalize(String typed) {
        if (typed == null) {
            return Optional.empty();
        }
        String code = typed.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
        if (code.length() != LENGTH || !code.chars().allMatch(c -> ALPHABET.indexOf(c) >= 0)) {
            return Optional.empty();
        }
        return Optional.of(code);
    }
}
