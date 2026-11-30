package com.open.spring.mvc.notifications;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps a burst of chat messages from becoming a burst of emails and texts, the way Slack
 * batches its email alerts. Two rules, both per person and per channel (email or sms):
 *
 * <ul>
 *   <li>one alert per conversation per cooldown: ten quick messages from Ada are one email;</li>
 *   <li>at most {@code hourlyCap} alerts an hour across every conversation, so a busy day can't
 *   fill someone's inbox or run up an SMS bill.</li>
 * </ul>
 *
 * In memory: a restart forgets it, which at worst sends one extra alert. Thread-safe.
 */
public class NotificationThrottle {

    private final Map<String, Instant> lastByConversation = new ConcurrentHashMap<>();
    private final Map<String, Deque<Instant>> recentByPerson = new ConcurrentHashMap<>();
    private final int hourlyCap;

    public NotificationThrottle(int hourlyCap) {
        this.hourlyCap = Math.max(1, hourlyCap);
    }

    /**
     * Whether an alert may go now; when it may, it is counted. {@code channel} is "email" or
     * "sms", {@code conversation} names the chat ("dm-12", "group-5").
     */
    public synchronized boolean allow(Long personId, String channel, String conversation, Duration cooldown, Instant now) {
        String conversationKey = personId + "|" + channel + "|" + conversation;
        Instant last = lastByConversation.get(conversationKey);
        if (last != null && last.plus(cooldown).isAfter(now)) {
            return false;
        }
        Deque<Instant> recent = recentByPerson.computeIfAbsent(personId + "|" + channel, key -> new ArrayDeque<>());
        Instant hourAgo = now.minus(Duration.ofHours(1));
        while (!recent.isEmpty() && !recent.peekFirst().isAfter(hourAgo)) {
            recent.pollFirst();
        }
        if (recent.size() >= hourlyCap) {
            return false;
        }
        recent.addLast(now);
        lastByConversation.put(conversationKey, now);
        return true;
    }

    /** Forgets a conversation's cooldown, so the very next message alerts again (used by tests). */
    public synchronized void reset() {
        lastByConversation.clear();
        recentByPerson.clear();
    }
}
