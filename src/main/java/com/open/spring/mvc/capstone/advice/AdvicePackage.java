package com.open.spring.mvc.capstone.advice;

/**
 * Marks capstone.advice for CallExceptionHandler's basePackageClasses, so its refusals are answered as
 * {"reason": ...} with Retry-After like every calls refusal.
 */
public interface AdvicePackage {
}
