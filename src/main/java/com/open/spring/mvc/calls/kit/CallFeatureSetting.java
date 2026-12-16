package com.open.spring.mvc.calls.kit;

/**
 * One setting a call page may read from GET /api/calls/settings (signed in), by its property name
 * after "calls.", like "display.pairing-enabled". The value is a Boolean or a Number and never a
 * secret; GET /api/calls/settings/public (signed out) answers only the Boolean ones.
 */
public interface CallFeatureSetting {

    String key();

    Object value();
}
