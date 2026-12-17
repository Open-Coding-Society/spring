package com.open.spring.mvc.calls.video;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a YouTube link a teacher pasted into Play a video: the 11-character video id and the second to
 * start at, or nothing for any other link. Only https links to www.youtube.com, youtube.com,
 * m.youtube.com, youtu.be and www.youtube-nocookie.com, with /watch?v=, /shorts/, /embed/, /live/ or
 * youtu.be's /<id>; no user, no port, no other scheme, no playlist without a video. The link is read as
 * text by the same expressions the call page's CallVideo.parse uses (tests/fixtures/video-links.json in
 * Pages is a byte-identical copy of this module's fixture), never fetched.
 */
public final class CallVideoLinks {

    /** A video to play: YouTube's id and the second it starts at. */
    public record Video(String id, int start) {
    }

    static final int MAX_LENGTH = 2048;
    static final int MAX_START = 86_400;
    private static final Set<String> HOSTS = Set.of("www.youtube.com", "youtube.com", "m.youtube.com", "youtu.be",
            "www.youtube-nocookie.com");
    private static final Pattern LINK = Pattern.compile("^https://([^/?#]+)(/[^?#]*)?(?:\\?([^#]*))?(?:#.*)?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern SHORT_PATH = Pattern.compile("^/([A-Za-z0-9_-]{11})$");
    private static final Pattern NAMED_PATH = Pattern.compile("^/(?:shorts|embed|live)/([A-Za-z0-9_-]{11})$");
    private static final Pattern TIME = Pattern.compile("^(?:(\\d{1,6})h)?(?:(\\d{1,6})m)?(?:(\\d{1,6})s?)?$");
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Cntrl}\\\\]");

    private CallVideoLinks() {
    }

    /** The video in this link, or empty when it is no link Play a video accepts. */
    public static Optional<Video> parse(String link) {
        if (link == null) {
            return Optional.empty();
        }
        String text = link.strip();
        if (text.isEmpty() || text.length() > MAX_LENGTH || SPACE.matcher(text).find()) {
            return Optional.empty();
        }
        Matcher parts = LINK.matcher(text);
        if (!parts.matches()) {
            return Optional.empty();
        }
        String host = parts.group(1).toLowerCase(Locale.ROOT);
        String path = parts.group(2) == null ? "" : parts.group(2);
        String query = parts.group(3) == null ? "" : parts.group(3);
        if (!HOSTS.contains(host)) {
            return Optional.empty();
        }
        Optional<String> id = idOf(host, path, query);
        return id.map(found -> new Video(found, startOf(query)));
    }

    private static Optional<String> idOf(String host, String path, String query) {
        if ("youtu.be".equals(host)) {
            return group(SHORT_PATH, path);
        }
        if ("/watch".equals(path)) {
            return param(query, "v").filter(value -> ID.matcher(value).matches());
        }
        return group(NAMED_PATH, path);
    }

    private static Optional<String> group(Pattern pattern, String path) {
        Matcher matcher = pattern.matcher(path);
        return matcher.matches() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    // The first value of a query parameter, as written (ids need no decoding, so an encoded one is refused).
    private static Optional<String> param(String query, String name) {
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String key = equals < 0 ? pair : pair.substring(0, equals);
            if (key.equals(name)) {
                return Optional.of(equals < 0 ? "" : pair.substring(equals + 1));
            }
        }
        return Optional.empty();
    }

    // t (90, 90s, 1m30s, 1h2m3s) or start (seconds); anything unreadable starts at the beginning.
    private static int startOf(String query) {
        Optional<String> time = param(query, "t").or(() -> param(query, "start"));
        if (time.isEmpty() || time.get().isEmpty()) {
            return 0;
        }
        Matcher matcher = TIME.matcher(time.get());
        if (!matcher.matches()) {
            return 0;
        }
        long seconds = number(matcher.group(1)) * 3600 + number(matcher.group(2)) * 60 + number(matcher.group(3));
        return (int) Math.min(MAX_START, seconds);
    }

    private static long number(String digits) {
        return digits == null ? 0 : Long.parseLong(digits);
    }
}
