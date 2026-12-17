package com.open.spring.mvc.calls.video;

/**
 * Who is on stage now in a call (the run of show's current slot), for calls.video.students: a student
 * may start a video only while they present.
 */
@FunctionalInterface
public interface CallVideoPresenters {

    /** Whether this identity holds the stage's current slot in this room. */
    boolean isOnStage(String roomName, String identity);
}
