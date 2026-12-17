package com.open.spring.mvc.capstone.handoff;

/**
 * Marks the handoff's package for CallExceptionHandler, so /api/capstone/handoff answers its refusals as /api/calls
 * does: {"reason": ...}, and 404 calls_disabled while calls are off.
 */
public interface TeamHandoffPackage {
}
