package com.open.spring.mvc.calls.security;

import java.util.Optional;
import java.util.Set;

/**
 * Routes a device, a guest or a bot calls with a key instead of a login (a paired TV's feed, a guest's
 * mesh beat, the caption bot's pass). CallKeyAuthenticationFilter runs on exactly these paths, before
 * the login filter: a valid key in header() becomes role(), and the handler still checks what the key
 * may do. A feature adds a @Component per kind of key; its paths go in SecurityConfig's calls block
 * (hasAuthority(role)) and in permissions.json under the role's group.
 */
public interface CallKeyRoute {

    /** The Authorization header, read as "Bearer <key>". */
    String BEARER = "Authorization";

    /** The exact request paths, with no path variables (they are also exempt from the site's rate limit). */
    Set<String> paths();

    /** The role a valid key gets: CallRoles.DISPLAY, GUEST or CAPTIONS. */
    String role();

    /** The header that carries the key: BEARER, or a header of its own such as X-Caption-Bot-Key. */
    String header();

    /**
     * The principal for this key (such as "display:42"), or empty when it is no valid key. Look the key up
     * by its hash (CallKeys.hash), or compare it with CallKeys.matches; never log it.
     */
    Optional<String> principalFor(String key);

    /** While the feature is off, the 404 reason every request to these paths gets (such as "pairing_disabled"). */
    default Optional<String> disabledReason() {
        return Optional.empty();
    }

    /** The 401 reason for a key that is no valid key (such as "UNPAIRED"). */
    default String refusedReason() {
        return "KEY_NOT_VALID";
    }
}
