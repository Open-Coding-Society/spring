package com.open.spring.mvc.calls.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallsProperties;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;
import jakarta.servlet.http.HttpServletRequest;

/**
 * The address a request came from, for the calls routes' per-address caps (a TV's codes, a guest's
 * joins). The site runs server.forward-headers-strategy=framework, whose wrapper answers getRemoteAddr()
 * with the leftmost X-Forwarded-For value, which anyone can send. So this unwraps to the container's
 * request for the socket's peer, and believes X-Real-IP only when the peer is one of calls.trusted-proxies
 * (the proxy in front of Spring sets it). Everything else in the app keeps its forwarding as it is.
 */
@Component
public class TrustedClientAddress {

    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9A-Fa-f:.]+");

    private final Set<String> trustedProxies;

    @Autowired
    public TrustedClientAddress(CallsProperties properties) {
        this(properties.getTrustedProxies());
    }

    public TrustedClientAddress(List<String> trustedProxies) {
        this.trustedProxies = trustedProxies.stream()
                .map(TrustedClientAddress::normalize)
                .filter(address -> !address.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public String of(HttpServletRequest request) {
        String peer = normalize(peerOf(request));
        if (trustedProxies.contains(peer)) {
            String real = normalize(request.getHeader("X-Real-IP"));
            if (!real.isEmpty()) {
                return real;
            }
        }
        return peer;
    }

    // The container's own request under any wrappers: its remote address is the socket's peer.
    private static String peerOf(ServletRequest request) {
        ServletRequest inner = request;
        while (inner instanceof ServletRequestWrapper wrapper) {
            inner = wrapper.getRequest();
        }
        return inner.getRemoteAddr();
    }

    // An IP literal in one spelling (so ::1 and 0:0:0:0:0:0:0:1 are one address), or "" for anything else.
    // Only literals are parsed, so nothing here ever looks a name up.
    static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String address = value.trim();
        boolean literal = IPV4.matcher(address).matches() || (address.contains(":") && IPV6.matcher(address).matches());
        if (!literal) {
            return "";
        }
        try {
            return InetAddress.getByName(address).getHostAddress();
        } catch (UnknownHostException e) {
            return "";
        }
    }
}
