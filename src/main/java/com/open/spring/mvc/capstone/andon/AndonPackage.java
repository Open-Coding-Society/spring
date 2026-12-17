package com.open.spring.mvc.capstone.andon;

/**
 * Marks the team pulse's package for CallExceptionHandler, so /api/andon answers its refusals as /api/calls does:
 * {"reason": ...}, and 404 calls_disabled while calls are off.
 */
public interface AndonPackage {
}
