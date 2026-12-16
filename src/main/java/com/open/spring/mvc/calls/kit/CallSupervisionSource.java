package com.open.spring.mvc.calls.kit;

import java.util.Set;

import com.open.spring.mvc.calls.CallParticipant;

/**
 * Supervisors of a call room beyond the people in its call, such as a teacher watching it from the
 * supervision wall. Only someone with a supervisor role (calls.policy.supervisor-roles) who is connected
 * to the room, in its call or its screen subgroup, counts; anyone else a source names is ignored.
 */
public interface CallSupervisionSource {

    Set<CallParticipant> supervisors(String roomName);
}
