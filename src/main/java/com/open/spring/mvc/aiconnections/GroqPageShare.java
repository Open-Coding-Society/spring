package com.open.spring.mvc.aiconnections;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Set;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.open.spring.mvc.aiconnections.AiProviderClient.GroqAnswer;

/**
 * How much of the school's Groq key Build with AI may use. Grading uses the same key, and Groq limits the
 * whole school at once, so pages get a small share of the day and take turns within each minute.
 * {@link GroqOutputBudget} does this for one graded answer; a page is many times longer.
 *
 * <p>Counted in memory: a restart starts the day again, and Groq's own limits still hold.
 */
@Service
public class GroqPageShare {

    /** What a page would find now: READY, USED_UP for today, or BUSY after Groq said no a moment ago. */
    public enum State {
        @JsonProperty("ready") READY,
        @JsonProperty("used_up") USED_UP,
        @JsonProperty("busy") BUSY
    }

    /** Waits in the thread that writes the page. */
    interface Pause {
        void sleep(Duration time) throws InterruptedException;
    }

    /** Groq's base limit. A request counts as its prompt plus the longest answer it allows. */
    static final int TOKENS_A_MINUTE = 8_000;
    /** A page is one request and the check of it another. */
    private static final int REQUESTS_A_PAGE = 2;
    /** After a refusal: grading needs the key, or the key itself doesn't work. */
    static final Duration REST = Duration.ofMinutes(10);
    private static final Set<Integer> REFUSALS = Set.of(401, 402, 403, 429);
    /** No answer in time (0), or JSON that Groq turned down (400, 422): it may have written the page, and counts it then. */
    private static final Set<Integer> MAYBE_WRITTEN = Set.of(0, 400, 422);
    static final String TOO_LONG = "too_long";
    static final String LINE_FULL = "line_full";
    /** Groq's minute starts when a request arrives, a moment after it was sent here. */
    private static final Duration MINUTE = Duration.ofSeconds(65);
    private static final Duration DAY = Duration.ofDays(1);
    /** Real prompts are 3.7 to 4 characters a token, so this errs on the safe side. */
    private static final double CHARS_A_TOKEN = 3.6;
    /** What Groq adds around the messages. */
    private static final int WRAPPING = 100;

    /** One request: when it went out, and its tokens. What it may take until the answer says what it took. */
    private static final class Spend {
        private final Instant at;
        private int tokens;

        private Spend(Instant at, int tokens) {
            this.at = at;
            this.tokens = tokens;
        }
    }

    private final boolean on;
    private final int tokensADay;
    private final int requestsADay;
    private final Clock clock;
    private final Pause pause;
    private final Deque<Spend> spends = new ArrayDeque<>();
    private Instant restsUntil = Instant.MIN;
    /** The one request that waits for room, or null. A second one would wait minutes, so it isn't sent. */
    private AiPrompt waiting;

    @Autowired
    public GroqPageShare(@Value("${ui-builder.ai.groq.enabled}") boolean on,
            @Value("${ui-builder.ai.groq.tokens-per-day}") int tokensADay,
            @Value("${ui-builder.ai.groq.requests-per-day}") int requestsADay) {
        this(on, tokensADay, requestsADay, Clock.systemUTC(), Thread::sleep);
    }

    GroqPageShare(boolean on, int tokensADay, int requestsADay, Clock clock, Pause pause) {
        this.on = on;
        this.tokensADay = tokensADay;
        this.requestsADay = requestsADay;
        this.clock = clock;
        this.pause = pause;
    }

    boolean isOn() {
        return on;
    }

    /** READY when a whole page and its check still fit in the day. */
    synchronized State state() {
        if (isResting()) {
            return State.BUSY;
        }
        return fitsToday(TOKENS_A_MINUTE, REQUESTS_A_PAGE) ? State.READY : State.USED_UP;
    }

    /** Why this request won't be sent, in a word for the log, or null when it may be. */
    synchronized String refusal(AiPrompt prompt) {
        int tokens = mostTokens(prompt);
        String refusal = refusal(tokens);
        return refusal == null && waiting != null && !mayGoFirst(prompt, tokens) ? LINE_FULL : refusal;
    }

    /** The check of a page somebody already has is shorter than the page that waits, and may fit before it. */
    private boolean mayGoFirst(AiPrompt prompt, int tokens) {
        return prompt.answerTokens() < waiting.answerTokens() && !untilRoom(tokens).isPositive();
    }

    private String refusal(int tokens) {
        return tokens > TOKENS_A_MINUTE ? TOO_LONG
                : isResting() ? "resting"
                : fitsToday(tokens, 1) ? null : "share_used_up";
    }

    /** Sends one request when the minute has room for it, and counts what it took. */
    String ask(AiPrompt prompt, Supplier<GroqAnswer> request) {
        Spend spend = takeTurn(prompt);
        try {
            GroqAnswer answer = request.get();
            settle(spend, answer.tokens());
            return answer.text();
        } catch (AiProviderFailure failure) {
            if (REFUSALS.contains(failure.getHttpStatus())) {
                rest();
            }
            if (!MAYBE_WRITTEN.contains(failure.getHttpStatus())) {
                forget(spend); // any other error costs no tokens
            }
            throw failure;
        }
    }

    /** Counts the request and returns when it may go out: now, or once the minute has room for it. */
    private Spend takeTurn(AiPrompt prompt) {
        int tokens = mostTokens(prompt);
        Duration wait;
        synchronized (this) {
            stopIf(refusal(prompt));
            wait = untilRoom(tokens);
            if (!wait.isPositive()) {
                return spend(tokens);
            }
            waiting = prompt;
        }
        try {
            while (true) {
                pause.sleep(wait);
                synchronized (this) {
                    // A shorter request may have gone first, or Groq may have said no, while this one waited.
                    stopIf(refusal(tokens));
                    wait = untilRoom(tokens);
                    if (!wait.isPositive()) {
                        return spend(tokens);
                    }
                }
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new AiProviderFailure(false, "The AI request was interrupted.");
        } finally {
            synchronized (this) {
                waiting = null;
            }
        }
    }

    private static void stopIf(String refusal) {
        if (LINE_FULL.equals(refusal)) {
            throw new AiProviderFailure.Busy("Another page is waiting for Groq.");
        }
        if (refusal != null) {
            throw new AiProviderFailure(true, "The school's Groq key can't write a page now.");
        }
    }

    private Spend spend(int tokens) {
        Spend spend = new Spend(clock.instant(), tokens);
        spends.addLast(spend);
        return spend;
    }

    /** How long until the minute before has room for this many tokens. */
    private Duration untilRoom(int tokens) {
        Instant now = clock.instant();
        int used = tokensIn(MINUTE, now);
        Instant room = now;
        for (Spend earlier : spends) {
            if (used + tokens <= TOKENS_A_MINUTE) {
                break;
            }
            Instant gone = earlier.at.plus(MINUTE);
            if (gone.isAfter(now)) {
                used -= earlier.tokens;
                room = gone;
            }
        }
        return Duration.between(now, room);
    }

    private synchronized void settle(Spend spend, int tokens) {
        if (tokens > 0) {
            spend.tokens = tokens;
        }
    }

    private synchronized void forget(Spend spend) {
        spends.remove(spend);
    }

    private synchronized void rest() {
        restsUntil = clock.instant().plus(REST);
    }

    private boolean isResting() {
        return restsUntil.isAfter(clock.instant());
    }

    private boolean fitsToday(int tokens, int requests) {
        Instant now = clock.instant();
        spends.removeIf(spend -> !spend.at.plus(DAY).isAfter(now));
        return tokensIn(DAY, now) + tokens <= tokensADay && spends.size() + requests <= requestsADay;
    }

    private int tokensIn(Duration time, Instant until) {
        return spends.stream().filter(spend -> spend.at.plus(time).isAfter(until)).mapToInt(spend -> spend.tokens).sum();
    }

    private static int mostTokens(AiPrompt prompt) {
        String words = prompt.instruction() + prompt.text();
        long plain = words.chars().filter(letter -> letter < 128).count();
        return (int) Math.ceil(plain / CHARS_A_TOKEN) + (int) (words.length() - plain) + WRAPPING + prompt.answerTokens();
    }
}
