package com.open.spring.mvc.calls.code;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.person.Person;

/** Writes a review note's record line into the call's chat as the person who wrote it (CallReviewChatLine). */
@FunctionalInterface
public interface CallReviewChat {

    void post(CallRoomEntity room, Person author, String line);
}
