package com.open.spring.mvc.calls.roomnotes;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallRecords;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.directmessages.DirectMessageService;
import com.open.spring.mvc.groups.GroupChatIdentityService.AuthenticatedIdentity;
import com.open.spring.mvc.groups.GroupChatRealtimeService;
import com.open.spring.mvc.person.Person;

/**
 * Writes a saved record's line into the call's chat as the teacher who saved it: the group's or DM's own
 * chat, or a course's class group's (CallRecords.chatOf). A chat that can't be written only loses the
 * line; the record is kept and opens from the room notes page.
 */
@Component
public class CallRoomNotesChatLine implements CallRoomNotesChat {

    private static final Logger logger = LoggerFactory.getLogger(CallRoomNotesChatLine.class);

    private final CallRecords records;
    private final GroupChatRealtimeService groupChats;
    private final DirectMessageService directMessages;

    public CallRoomNotesChatLine(CallRecords records, GroupChatRealtimeService groupChats, DirectMessageService directMessages) {
        this.records = records;
        this.groupChats = groupChats;
        this.directMessages = directMessages;
    }

    @Override
    public void saved(CallRoomEntity room, Person author, long recordId, String title) {
        Optional<CallRecords.Chat> chat = records.chatOf(room.getContextType(), room.getContextKey());
        if (chat.isEmpty()) {
            logger.warn("Call room {} has no chat, so its notes record {} isn't announced", room.getId(), recordId);
            return;
        }
        String line = CallRoomNotesChat.line(recordId, title);
        long chatId = Long.parseLong(chat.get().contextKey());
        if (chat.get().contextType() == CallContextType.DM) {
            directMessages.postRecord(chatId, author, line, false);
        } else {
            groupChats.publishRecord(chatId, line, new AuthenticatedIdentity(author.getUid(), author.getName()));
        }
    }
}
