package com.open.spring.mvc.calls.events;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallDecision;
import com.open.spring.mvc.calls.kit.CallJoinContext;
import com.open.spring.mvc.calls.kit.CallJoinRule;

/**
 * Who goes into an event's room on its day, when calls.events.enforce-windows is on: students and mentors only
 * from calls.events.window-lead-minutes before a window's start to its end (OUTSIDE_WINDOW otherwise), the
 * same for a Galène pass and a mesh pass. Teachers and admins, other days and rooms without windows are left
 * to the other rules (CallEventWindowService.check).
 */
@Component
public class CallEventWindowRule implements CallJoinRule {

    private final CallEventWindowService windows;

    public CallEventWindowRule(CallEventWindowService windows) {
        this.windows = windows;
    }

    @Override
    public Optional<CallDecision> check(CallJoinContext context) {
        return windows.check(context.room(), context.joining());
    }
}
