package com.open.spring.mvc.calls.pairing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** The code a TV shows and the key it keeps: easy to read off a wall, impossible to guess. */
class CallDisplayCodesTest {

    private final SecureRandom random = new SecureRandom();

    @Test
    void aCodeIsSixCharactersNoneOfThemEasyToMisread() {
        for (String confusing : new String[] {"0", "1", "I", "L", "O"}) {
            assertTrue(!CallDisplayCodes.ALPHABET.contains(confusing), confusing + " looks like another character");
        }
        for (int i = 0; i < 200; i++) {
            String code = CallDisplayCodes.newCode(random);
            assertEquals(6, code.length());
            assertTrue(code.chars().allMatch(c -> CallDisplayCodes.ALPHABET.indexOf(c) >= 0), code);
        }
    }

    @Test
    void codesAreDrawnAtRandom() {
        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            codes.add(CallDisplayCodes.newCode(random));
        }
        assertTrue(codes.size() > 990, "only " + codes.size() + " different codes in 1000");
    }

    @Test
    void aDeviceKeyIsThirtyTwoRandomBytesThatFitAHeader() {
        String key = CallDisplayCodes.newKey(random);

        assertEquals(43, key.length());
        assertEquals(32, Base64.getUrlDecoder().decode(key).length);
        assertTrue(CallDisplayCodes.looksLikeAKey(key));
        assertTrue(!CallDisplayCodes.looksLikeAKey(key + "x"));
        assertTrue(!CallDisplayCodes.looksLikeAKey("not a key"));
        assertTrue(!CallDisplayCodes.looksLikeAKey(null));
    }

    @Test
    void aTypedCodeIsReadTheWayATeacherTypesIt() {
        assertEquals(Optional.of("K7M2QX"), CallDisplayCodes.normalize(" k7m-2qx "));
        assertEquals(Optional.of("K7M2QX"), CallDisplayCodes.normalize("K7M 2QX"));
        assertEquals(Optional.empty(), CallDisplayCodes.normalize("K7M2Q"));
        assertEquals(Optional.empty(), CallDisplayCodes.normalize("K7M2QXX"));
        assertEquals(Optional.empty(), CallDisplayCodes.normalize("K7M2Q0"));
        assertEquals(Optional.empty(), CallDisplayCodes.normalize(""));
        assertEquals(Optional.empty(), CallDisplayCodes.normalize(null));
    }
}
