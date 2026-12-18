package com.open.spring.mvc.calls.code;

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
 * A review note's line in the call's chat, as its author: the group's or DM's own chat, or a course's class group's
 * (CallRecords.chatOf), the way room notes announce themselves (CallRoomNotesChatLine). A chat that can't be written
 * only loses the line: the note is still on every laptop. The note's text is never logged.
 */
@Component
public class CallReviewChatLine implements CallReviewChat {

    private static final Logger logger = LoggerFactory.getLogger(CallReviewChatLine.class);

    private final CallRecords records;
    private final GroupChatRealtimeService groupChats;
    private final DirectMessageService directMessages;

    public CallReviewChatLine(CallRecords records, GroupChatRealtimeService groupChats, DirectMessageService directMessages) {
        this.records = records;
        this.groupChats = groupChats;
        this.directMessages = directMessages;
    }

    @Override
    public void post(CallRoomEntity room, Person author, String line) {
        Optional<CallRecords.Chat> chat = records.chatOf(room.getContextType(), room.getContextKey());
        if (chat.isEmpty()) {
            logger.warn("Call room {} has no chat, so a review note isn't in it", room.getId());
            return;
        }
        try {
            long chatId = Long.parseLong(chat.get().contextKey());
            if (chat.get().contextType() == CallContextType.DM) {
                directMessages.postRecord(chatId, author, line, false);
            } else {
                groupChats.publishRecord(chatId, line, new AuthenticatedIdentity(author.getUid(), author.getName()));
            }
        } catch (RuntimeException e) {
            logger.warn("Call room {}: a review note's chat line couldn't be written ({})", room.getId(), e.getClass().getSimpleName());
        }
    }
}
