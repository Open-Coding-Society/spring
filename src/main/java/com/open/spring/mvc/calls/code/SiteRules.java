package com.open.spring.mvc.calls.code;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;

import com.open.spring.mvc.calls.CallException;

/**
 * Which sites a room TV may frame (Our site on the TV), read the same way as the call page's site-rules.js:
 * both check src/test/resources/calls/site-urls.json, byte for byte the pages' tests/fixtures/site-urls.json.
 *
 * Only https on a one-label *.github.io host or pages.opencodingsociety.com, or an exact calls.sites.extra-hosts
 * entry (host or host:port; plain http only when that entry is localhost or 127.0.0.1, for test setups). No user
 * info, no port but an extra host's, ASCII only, a path and query of at most 512 characters, and a fragment of
 * letters, digits and ._~/- only (so no "javascript:" or markup rides along in it).
 */
public final class SiteRules {

    /** A site as the TV frames it: the link rebuilt from its checked parts, and its host (with a port, if any). */
    public record Site(String url, String scheme, String host, String path) {
        public String origin() {
            return scheme + "://" + host;
        }
    }

    static final int MAX_LINK = 2048;
    static final int MAX_PATH = 512;
    static final String OCS_HOST = "pages.opencodingsociety.com";

    private static final Pattern LINK = Pattern.compile("([A-Za-z][A-Za-z0-9+.-]*)://([^/?#]*)([^?#]*)(\\?[^#]*)?(#.*)?");
    private static final Pattern HOST = Pattern.compile(
            "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*");
    private static final Pattern PAGES_HOST = Pattern.compile("[a-z0-9][a-z0-9-]{0,38}\\.github\\.io");
    private static final Pattern PORT = Pattern.compile("[1-9][0-9]{0,4}");
    private static final Pattern PATH = Pattern.compile("(?:[A-Za-z0-9._~!$&'()*+,;=:@/-]|%[0-9A-Fa-f]{2})*");
    private static final Pattern QUERY = Pattern.compile("(?:[A-Za-z0-9._~!$&'()*+,;=:@/?-]|%[0-9A-Fa-f]{2})*");
    private static final Pattern FRAGMENT = Pattern.compile("[A-Za-z0-9._~/-]{0,128}");
    private static final Set<String> LOCAL = Set.of("localhost", "127.0.0.1");

    private SiteRules() {
    }

    /** The site, or empty for any link the TV may not frame. */
    public static Optional<Site> check(String raw, Collection<String> extraHosts) {
        String text = trim(raw);
        if (text.isEmpty() || text.length() > MAX_LINK) {
            return Optional.empty();
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c <= 0x20 || c >= 0x7F || c == '\\') {
                return Optional.empty();
            }
        }
        Matcher link = LINK.matcher(text);
        if (!link.matches()) {
            return Optional.empty();
        }
        String scheme = link.group(1).toLowerCase(Locale.ROOT);
        String authority = link.group(2);
        if (authority.isEmpty() || authority.contains("@")) {
            return Optional.empty();
        }
        String host = authority;
        String port = null;
        int colon = authority.lastIndexOf(':');
        if (colon >= 0) {
            host = authority.substring(0, colon);
            port = authority.substring(colon + 1);
            if (!PORT.matcher(port).matches() || Integer.parseInt(port) > 65535) {
                return Optional.empty();
            }
        }
        host = host.toLowerCase(Locale.ROOT);
        if (!HOST.matcher(host).matches()) {
            return Optional.empty();
        }
        String hostPort = port == null ? host : host + ":" + port;
        String path = link.group(3).isEmpty() ? "/" : link.group(3);
        String query = link.group(4) == null ? "" : link.group(4);
        String fragment = link.group(5) == null ? "" : link.group(5);
        if (!path.startsWith("/") || !PATH.matcher(path).matches() || !QUERY.matcher(query.isEmpty() ? "" : query.substring(1)).matches()
                || path.length() + query.length() > MAX_PATH) {
            return Optional.empty();
        }
        if (!fragment.isEmpty() && !FRAGMENT.matcher(fragment.substring(1)).matches()) {
            return Optional.empty();
        }
        if (!allowedHost(scheme, host, port, hostPort, extraHosts)) {
            return Optional.empty();
        }
        String rest = path + query + fragment;
        return Optional.of(new Site(scheme + "://" + hostPort + rest, scheme, hostPort, rest));
    }

    /** The site, or 400 SITE_NOT_ALLOWED. */
    public static Site require(String raw, Collection<String> extraHosts) {
        return check(raw, extraHosts).orElseThrow(() -> new CallException(HttpStatus.BAD_REQUEST, "SITE_NOT_ALLOWED"));
    }

    /** calls.sites.extra-hosts as a list: comma-separated, trimmed, lower case, blanks dropped. */
    public static List<String> hosts(String setting) {
        List<String> hosts = new ArrayList<>();
        if (setting == null) {
            return hosts;
        }
        for (String entry : setting.split(",")) {
            String host = entry.trim().toLowerCase(Locale.ROOT);
            if (!host.isEmpty()) {
                hosts.add(host);
            }
        }
        return hosts;
    }

    private static boolean allowedHost(String scheme, String host, String port, String hostPort, Collection<String> extraHosts) {
        for (String entry : extraHosts == null ? List.<String>of() : extraHosts) {
            if (entry != null && entry.trim().toLowerCase(Locale.ROOT).equals(hostPort)) {
                return "https".equals(scheme) || ("http".equals(scheme) && LOCAL.contains(host));
            }
        }
        if (!"https".equals(scheme) || port != null) {
            return false;
        }
        return OCS_HOST.equals(host) || PAGES_HOST.matcher(host).matches();
    }

    // The ends of what a person pasted, as the pages trim them: spaces and control characters only.
    private static String trim(String raw) {
        if (raw == null) {
            return "";
        }
        int start = 0;
        int end = raw.length();
        while (start < end && raw.charAt(start) <= 0x20) {
            start++;
        }
        while (end > start && raw.charAt(end - 1) <= 0x20) {
            end--;
        }
        return raw.substring(start, end);
    }
}
