package com.open.spring.mvc.calls.broadcast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * Which student segments each paired screen takes: the school's (on unless turned off) and, beyond the
 * class its room belongs to, any other classes'. Kept in memory with the screens' other live state, so a
 * restart puts every screen back on the defaults. A teacher's own broadcasts ignore channels: they go
 * to the screens the teacher picks.
 */
@Component
public class CallBroadcastChannels {

    /** A screen's channels: school segments, and other classes whose segments it also takes. */
    public record Channels(boolean school, List<String> courses) {}

    static final Channels DEFAULT = new Channels(true, List.of());
    private static final int MAX_COURSES = 20;

    private final Map<Long, Channels> byScreen = new ConcurrentHashMap<>();

    public Channels of(long screenId) {
        return byScreen.getOrDefault(screenId, DEFAULT);
    }

    /** Sets a screen's channels; class names are kept in capitals, as the class groups are named. */
    public Channels set(long screenId, boolean school, List<String> courses) {
        List<String> clean = new ArrayList<>();
        if (courses != null) {
            for (String course : courses) {
                String name = course == null ? "" : course.trim().toUpperCase(Locale.ROOT);
                if (!name.isEmpty() && !clean.contains(name) && clean.size() < MAX_COURSES) {
                    clean.add(name);
                }
            }
        }
        Channels channels = new Channels(school, List.copyOf(clean));
        byScreen.put(screenId, channels);
        return channels;
    }

    public void forget(long screenId) {
        byScreen.remove(screenId);
    }
}
