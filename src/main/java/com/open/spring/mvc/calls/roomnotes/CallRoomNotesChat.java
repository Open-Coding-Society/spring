package com.open.spring.mvc.calls.roomnotes;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.person.Person;

/**
 * Where a saved record is announced: a [[notes|recordId]] line, with the record's title, in the call's
 * chat (CallRoomNotesChatLine), which Messages draws as a link to the record. Spring writes it, so the
 * call page never posts into a chat itself, and a course's call lands in its class group's chat like
 * its call records do.
 */
@FunctionalInterface
public interface CallRoomNotesChat {

    void saved(CallRoomEntity room, Person author, long recordId, String title);

    /**
     * The chat line: the marker, then the title as words. A title's brackets and line breaks become
     * spaces, so it can't end the line or add a marker of its own.
     */
    static String line(long recordId, String title) {
        String words = title == null ? "" : title.replaceAll("\\[\\[[^\\]]*\\]\\]|[\\[\\]\\r\\n\\\\]+", " ")
                .replaceAll("\\s+", " ").trim();
        return "[[notes|" + recordId + "]] " + (words.isEmpty() ? "Call notes" : words);
    }
}
