package com.open.spring.mvc.calls.kit;

import java.util.Set;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallIdentity;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallPresence;
import com.open.spring.mvc.calls.CallsProperties;

/**
 * Makes the identity of a pass that isn't a person's (CallServiceIdentityKind): the caption bot's, a
 * WHIP station's, a room device's. A feature registers one before it hands out the pass. Spring then
 * lets it into a room only while a supervisor is connected, lists it in the room's people with
 * service: kind, never counts it as a person or a supervisor, and sends it out with
 * WAITING_FOR_SUPERVISOR when the last supervisor leaves, under Galène and mesh alike.
 */
@Component
public class CallServiceIdentities {

    private final CallPresence presence;
    private final CallsProperties properties;

    public CallServiceIdentities(CallPresence presence, CallsProperties properties) {
        this.presence = presence;
        this.properties = properties;
    }

    /** The identity for this kind and key (the device's or bot's own id), registered as a service; it has no uid and no roles. */
    public CallParticipant register(CallServiceIdentityKind kind, String key) {
        String identity = CallIdentity.ofKind(kind.kind(), key, properties.identityKey());
        presence.rememberService(identity, new CallPresence.Service(kind.kind(), kind.label()));
        return new CallParticipant(identity, null, Set.of());
    }

    /** The service is gone (a device unpaired, captions turned off): a pass with this identity gets nobody in. */
    public void forget(String identity) {
        presence.forgetService(identity);
    }

    public boolean isService(String identity) {
        return presence.serviceOf(identity) != null;
    }
}
