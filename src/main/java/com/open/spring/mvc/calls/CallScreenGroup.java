package com.open.spring.mvc.calls;

/**
 * A call room's screen subgroup on Galène, <group>/<room>/screen: only the shared screens a presenter
 * allowed onto the room display are sent there, and room TVs, lap screens and booths watch it instead of
 * the call, so a TV never receives anyone's camera or microphone. Galène makes it on first use
 * (auto-subgroups in the group's description file, whose permissions it shares). Spring's connection to it
 * is a room of its own to GaleneModerators, named by of(room); its joins and leaves reach
 * CallConnectionService under that name. Mesh calls have no subgroup.
 */
public final class CallScreenGroup {

    public static final String SUFFIX = "/screen";

    private CallScreenGroup() {
    }

    /** The screen subgroup's name for a room. */
    public static String of(String room) {
        return room + SUFFIX;
    }

    /** Whether a name Galène reported is a screen subgroup's. */
    public static boolean isScreen(String roomName) {
        return roomName != null && roomName.endsWith(SUFFIX);
    }

    /** The call room a screen subgroup belongs to. */
    public static String roomOf(String screenRoom) {
        return screenRoom.substring(0, screenRoom.length() - SUFFIX.length());
    }
}
