package com.open.spring.mvc.notifications;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;

/**
 * Finds who a group message @mentions, and which thread it belongs to. Pure, so it is tested
 * on its own.
 *
 * Pages' mention menu (Messages' mentions.js) writes a mention as {@code @} and the person's
 * name as the group lists it ("@Ada Lovelace"); a uid works too ("@ada"). {@code @here},
 * {@code @channel} and {@code @everyone} mention the whole group, but only a group of at most
 * {@link #WHOLE_GROUP_LIMIT} people, so nobody can email a whole class at once.
 *
 * The chat's markers ([[reply:…]], [[files:…]], [[code:…]], [[thread:…]]) are taken out first:
 * a quoted "@Ada" in a reply's excerpt, or one inside a code block, is not a mention.
 */
public final class MentionParser {

    public static final int WHOLE_GROUP_LIMIT = 50;

    /** A thread reply's body starts with this marker, naming the message it replies under. */
    private static final Pattern THREAD_MARKER = Pattern.compile("^\\s*\\[\\[thread:([A-Za-z0-9-]{1,64})\\]\\]");
    private static final Pattern ANY_MARKER = Pattern.compile("\\[\\[(reply|event|lesson|files|code|pin|unpin|thread):[^\\[\\]]*\\]\\]");
    private static final Pattern WHOLE_GROUP = Pattern.compile("(?<![\\p{L}\\p{N}_])@(here|channel|everyone)(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE);

    private MentionParser() {
    }

    /** Someone who can be mentioned: their id, display name and uid. */
    public record Member(Long id, String name, String uid) {
    }

    /** The message's words as a reader sees them: no markers, no HTML. */
    public static String plainText(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        String withoutMarkers = ANY_MARKER.matcher(body).replaceAll(" ");
        return Jsoup.parse(withoutMarkers).text().replace(' ', ' ').replaceAll("\\s+", " ").trim();
    }

    /** The id of the message a thread reply sits under, or empty for an ordinary message. */
    public static Optional<String> threadParent(String body) {
        if (body == null) {
            return Optional.empty();
        }
        Matcher matcher = THREAD_MARKER.matcher(body);
        return matcher.find() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    /** Whether the body mentions the whole group with @here, @channel or @everyone. */
    public static boolean mentionsWholeGroup(String body) {
        return WHOLE_GROUP.matcher(plainText(body)).find();
    }

    /**
     * The ids of the members {@code body} mentions, in the order the members were given. A
     * whole-group mention adds everyone when the group is small enough.
     */
    public static Set<Long> mentioned(String body, Collection<Member> members) {
        Set<Long> found = new LinkedHashSet<>();
        String text = plainText(body);
        if (text.indexOf('@') < 0 || members == null) {
            return found;
        }
        boolean everyone = members.size() <= WHOLE_GROUP_LIMIT && WHOLE_GROUP.matcher(text).find();
        String lower = text.toLowerCase(Locale.ROOT);
        for (Member member : members) {
            if (member == null || member.id() == null) {
                continue;
            }
            if (everyone || mentionsName(lower, member.name()) || mentionsName(lower, member.uid())) {
                found.add(member.id());
            }
        }
        return found;
    }

    // "@name" followed by something that can't continue a name, so "@Ada" doesn't match "@Adam".
    private static boolean mentionsName(String lowerText, String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        String needle = "@" + name.trim().toLowerCase(Locale.ROOT);
        for (int at = lowerText.indexOf(needle); at >= 0; at = lowerText.indexOf(needle, at + 1)) {
            boolean startsClean = at == 0 || !isNameChar(lowerText.charAt(at - 1));
            int end = at + needle.length();
            boolean endsClean = end >= lowerText.length() || !isNameChar(lowerText.charAt(end));
            if (startsClean && endsClean) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
