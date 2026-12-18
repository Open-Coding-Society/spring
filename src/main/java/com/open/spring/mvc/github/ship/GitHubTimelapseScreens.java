package com.open.spring.mvc.github.ship;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * Which classes' TVs show the built-in-public slide: none until a teacher turns it on for a class (the safe
 * default), kept in memory like the screens' channels (CallBroadcastChannels), so a Spring restart turns every
 * class's slide off again. At most MAX_COURSES classes.
 */
@Component
public class GitHubTimelapseScreens {

    static final int MAX_COURSES = 20;

    private final Set<String> on = ConcurrentHashMap.newKeySet();

    public boolean isOn(String course) {
        return course != null && on.contains(name(course));
    }

    /** Turns a class's slide on or off; past MAX_COURSES a new class stays off. Says whether it is on now. */
    public synchronized boolean set(String course, boolean show) {
        String name = name(course);
        if (!show) {
            on.remove(name);
        } else if (on.size() < MAX_COURSES) {
            on.add(name);
        }
        return on.contains(name);
    }

    public Set<String> courses() {
        return new TreeSet<>(on);
    }

    // Class names are kept in capitals, as the class groups are named.
    static String name(String course) {
        return course == null ? "" : course.trim().toUpperCase(Locale.ROOT);
    }
}
