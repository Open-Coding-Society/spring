package com.open.spring.mvc.calls.guests;

import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.security.CallKeyRoute;
import com.open.spring.mvc.calls.security.CallRoles;

/**
 * A guest speaker's key on the six guest mesh routes: the key filter turns a key whose invite is open into
 * ROLE_CALL_GUEST with the principal "guest:<invite id>"; any other key is 401 INVITE_EXPIRED. The key rides
 * the Authorization header, never a URL. While guest speakers are off, the routes answer 404 GUESTS_OFF.
 */
@Component
public class CallGuestMeshKeyRoute implements CallKeyRoute {

    static final Set<String> PATHS = Set.of("/api/calls/guests/mesh/join", "/api/calls/guests/mesh/hello",
            "/api/calls/guests/mesh/beat", "/api/calls/guests/mesh/signal", "/api/calls/guests/mesh/state",
            "/api/calls/guests/mesh/leave");

    private final CallGuestSpeakers speakers;
    private final CallsProperties properties;
    private final CallGuestProperties guests;

    public CallGuestMeshKeyRoute(CallGuestSpeakers speakers, CallsProperties properties, CallGuestProperties guests) {
        this.speakers = speakers;
        this.properties = properties;
        this.guests = guests;
    }

    @Override
    public Set<String> paths() {
        return PATHS;
    }

    @Override
    public String role() {
        return CallRoles.GUEST;
    }

    @Override
    public String header() {
        return BEARER;
    }

    @Override
    public Optional<String> principalFor(String key) {
        return speakers.principalFor(key);
    }

    @Override
    public Optional<String> disabledReason() {
        if (!properties.isEnabled()) {
            return Optional.of("calls_disabled");
        }
        return guests.isSpeakersEnabled() ? Optional.empty() : Optional.of("GUESTS_OFF");
    }

    @Override
    public String refusedReason() {
        return CallGuestSpeakers.EXPIRED;
    }
}
