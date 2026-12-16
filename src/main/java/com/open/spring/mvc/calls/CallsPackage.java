package com.open.spring.mvc.calls;

/**
 * Marks the calls packages (this one and everything under it, such as calls.pairing and calls.relay)
 * for CallExceptionHandler. A feature whose controllers live elsewhere adds its own marker class to the
 * handler's basePackageClasses instead of listing each controller.
 */
public interface CallsPackage {
}
