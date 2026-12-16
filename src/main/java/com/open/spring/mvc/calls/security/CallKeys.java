package com.open.spring.mvc.calls.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Device, guest and bot keys: only their SHA-256 hashes are kept, a key is compared as a hash in
 * constant time, and a key travels only in a header, never in a URL or a log.
 */
public final class CallKeys {

    private CallKeys() {
    }

    /** The key's SHA-256, as 64 hex characters: what a table or a setting keeps instead of the key. */
    public static String hash(String key) {
        return HexFormat.of().formatHex(digest(key));
    }

    /** Whether this key is the one with this hash, in time that doesn't depend on where they differ. */
    public static boolean matches(String key, String expectedHash) {
        if (key == null || key.isEmpty() || expectedHash == null) {
            return false;
        }
        byte[] expected;
        try {
            expected = HexFormat.of().parseHex(expectedHash);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return MessageDigest.isEqual(digest(key), expected);
    }

    /** The key in an Authorization: Bearer header, or empty. */
    public static Optional<String> bearer(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return Optional.empty();
        }
        String key = authorization.substring("Bearer ".length()).trim();
        return key.isEmpty() ? Optional.empty() : Optional.of(key);
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
