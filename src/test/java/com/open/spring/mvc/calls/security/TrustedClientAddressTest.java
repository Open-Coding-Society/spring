package com.open.spring.mvc.calls.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.ForwardedHeaderFilter;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The address a request came from, for the per-address caps: the socket's peer, or the X-Real-IP the
 * proxy in front of Spring set when the peer is that proxy. X-Forwarded-For, which anyone can send and
 * which server.forward-headers-strategy=framework reads into getRemoteAddr(), is never believed.
 */
class TrustedClientAddressTest {

    private final TrustedClientAddress addresses = new TrustedClientAddress(List.of("127.0.0.1", "::1"));

    private static MockHttpServletRequest from(String peer) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/calls/displays/codes");
        request.setRemoteAddr(peer);
        return request;
    }

    // The request as the controller gets it, after Spring's forwarded-header wrapper.
    private static HttpServletRequest throughTheForwardedHeaderFilter(MockHttpServletRequest request) throws Exception {
        HttpServletRequest[] seen = new HttpServletRequest[1];
        new ForwardedHeaderFilter().doFilter(request, new MockHttpServletResponse(),
                (wrapped, response) -> seen[0] = (HttpServletRequest) wrapped);
        return seen[0];
    }

    @Test
    void aSpoofedForwardedForIsIgnored() throws Exception {
        MockHttpServletRequest request = from("203.0.113.9");
        request.addHeader("X-Forwarded-For", "10.0.0.1");
        request.addHeader("X-Real-IP", "10.0.0.2");

        HttpServletRequest wrapped = throughTheForwardedHeaderFilter(request);

        assertEquals("10.0.0.1", wrapped.getRemoteAddr(), "what the framework strategy believes");
        assertEquals("203.0.113.9", addresses.of(wrapped));
    }

    @Test
    void theProxysRealIpIsBelievedOnlyFromTheProxy() throws Exception {
        MockHttpServletRequest request = from("127.0.0.1");
        request.addHeader("X-Forwarded-For", "10.0.0.1, 198.51.100.7");
        request.addHeader("X-Real-IP", "198.51.100.7");

        assertEquals("198.51.100.7", addresses.of(throughTheForwardedHeaderFilter(request)));
        // ::1 written out in full is still the proxy, and one address counts as one whichever way it's written
        MockHttpServletRequest ipv6 = from("0:0:0:0:0:0:0:1");
        ipv6.addHeader("X-Real-IP", "2001:db8::7");
        MockHttpServletRequest same = from("::1");
        same.addHeader("X-Real-IP", "2001:0db8:0:0:0:0:0:0007");
        assertEquals(addresses.of(same), addresses.of(ipv6));
        assertEquals("2001:db8:0:0:0:0:0:7", addresses.of(ipv6));
    }

    @Test
    void withoutAUsableRealIpTheProxyItselfCounts() {
        MockHttpServletRequest none = from("127.0.0.1");
        MockHttpServletRequest garbage = from("127.0.0.1");
        garbage.addHeader("X-Real-IP", "not an address; drop table");
        MockHttpServletRequest hostname = from("127.0.0.1");
        hostname.addHeader("X-Real-IP", "evil.example.com");

        assertEquals("127.0.0.1", addresses.of(none));
        assertEquals("127.0.0.1", addresses.of(garbage));
        assertEquals("127.0.0.1", addresses.of(hostname), "never a name to look up");
    }
}
