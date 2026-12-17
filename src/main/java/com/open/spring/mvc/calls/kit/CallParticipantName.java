package com.open.spring.mvc.calls.kit;

import java.util.Optional;

/**
 * A name for someone in a call who has no account, such as a guest speaker. CallDirectory asks these in
 * order for a participant with no uid, and the first name found is the one the room's pages show; someone
 * with an account is always named by it. A feature adds one as a @Component.
 */
public interface CallParticipantName {

    /** The name this identity goes by in the room, or empty when this feature doesn't know them. */
    Optional<String> nameOf(String roomName, String identity);
}
