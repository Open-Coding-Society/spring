package com.open.spring.mvc.calls.kit;

import java.util.Optional;

import com.open.spring.mvc.calls.CallDecision;

/**
 * An extra rule for joining a call, run after CallPolicy allowed it, both when a pass is asked for and
 * when the page arrives. Empty lets the person in; a decision (CallDecision.refused with WAIT or DENY
 * and a reason code the page shows) keeps them out.
 */
public interface CallJoinRule {

    Optional<CallDecision> check(CallJoinContext context);
}
