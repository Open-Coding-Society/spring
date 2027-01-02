package com.open.spring.mvc.aiconnections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.open.spring.mvc.aiconnections.AiProviderClient.GroqAnswer;
import com.open.spring.mvc.aiconnections.GroqPageShare.State;

class GroqPageShareTest {
    /** With the few seconds a request may take to reach Groq. */
    private static final Duration MINUTE = Duration.ofSeconds(65);

    private final FakeHouseServer.TestClock clock = new FakeHouseServer.TestClock(Instant.parse("2027-01-04T17:00:00Z"));
    private final List<Duration> waits = new ArrayList<>();
    private Runnable meanwhile = () -> {};
    private GroqPageShare share = share(60_000, 20);

    private GroqPageShare share(int tokensADay, int requestsADay) {
        return new GroqPageShare(true, tokensADay, requestsADay, clock, wait -> {
            waits.add(wait);
            meanwhile.run();
            clock.advance(wait);
        });
    }

    /** About 3,000 tokens of instructions and notes, and 2,800 for the answer: an ordinary page. */
    private static AiPrompt page() {
        return prompt("x".repeat(10_400), 2_800);
    }

    private static AiPrompt prompt(String text, int answerTokens) {
        return new AiPrompt(AiPrompt.Kind.JSON, text, 0, "", List.of(), Map.of(), Duration.ofSeconds(60), 0.3,
                Duration.ofMinutes(8), answerTokens);
    }

    private static AiPrompt check() {
        return prompt("x".repeat(3_600), 1_000);
    }

    private static Supplier<GroqAnswer> took(int tokens) {
        return () -> new GroqAnswer("{}", tokens);
    }

    private static Supplier<GroqAnswer> fails(int status) {
        return () -> {
            throw new AiProviderFailure(true, "no", status);
        };
    }

    @Test
    void anOrdinaryPageIsSentAtOnce() {
        assertEquals(State.READY, share.state());
        assertEquals("{}", share.ask(page(), took(4_700)));
        assertEquals(List.of(), waits);
    }

    @Test
    void aPageAndItsCheckFitInOneMinuteAndTheNextPageWaitsForItsOwn() {
        share.ask(page(), took(4_700));
        clock.advance(Duration.ofSeconds(5));
        share.ask(check(), took(1_300));
        assertEquals(List.of(), waits);
        clock.advance(Duration.ofSeconds(5));
        share.ask(page(), took(4_700));
        assertEquals(List.of(MINUTE.minusSeconds(10)), waits); // until the first page is a minute old
    }

    @Test
    void twoPagesAskedForTogetherTakeTurns() {
        share.ask(page(), () -> {
            // While the first is being written, all it asked for counts.
            share.ask(page(), took(4_700));
            return new GroqAnswer("{}", 4_700);
        });
        assertEquals(List.of(MINUTE), waits);
    }

    @Test
    void oneRequestWaitsAtATimeAndTheNextHearsThatItIsBusy() {
        share.ask(page(), took(4_700));
        meanwhile = () -> {
            assertEquals("line_full", share.refusal(page()));
            assertThrows(AiProviderFailure.Busy.class, () -> share.ask(page(), took(4_700)));
        };
        share.ask(page(), took(4_700));
        assertEquals(List.of(MINUTE), waits);
        assertEquals("{}", share.ask(check(), took(1_300)));
    }

    /** However short it is: a class pressing one after another would keep the first of them waiting. */
    @Test
    void aPageNeverGoesBeforeThePageThatWaits() {
        share.ask(page(), took(4_700));
        AiPrompt brief = prompt("x".repeat(360), 2_800);
        assertEquals(null, share.refusal(brief)); // it fits beside the first
        meanwhile = () -> assertThrows(AiProviderFailure.Busy.class, () -> share.ask(brief, took(1_000)));
        share.ask(page(), took(4_700));
        assertEquals(List.of(MINUTE), waits);
    }

    /** It is the second half of a page somebody already has. */
    @Test
    void aCheckThatFitsGoesBeforeThePageThatWaits() {
        share.ask(page(), took(4_700));
        List<String> order = new ArrayList<>();
        meanwhile = () -> share.ask(check(), () -> {
            order.add("check");
            return new GroqAnswer("{}", 1_300);
        });
        share.ask(page(), () -> {
            order.add("page");
            return new GroqAnswer("{}", 4_700);
        });
        assertEquals(List.of("check", "page"), order);
    }

    @Test
    void aRequestThatWaitedLooksAgainWhetherTheMinuteHasRoom() {
        share.ask(page(), took(4_700));
        meanwhile = () -> {
            meanwhile = () -> {};
            share.ask(check(), took(3_000)); // longer than most, and it goes out a minute before the page wakes
            clock.advance(Duration.ofSeconds(-20)); // the page wakes early
        };
        share.ask(page(), took(4_700));
        assertEquals(List.of(MINUTE, Duration.ofSeconds(20)), waits);
    }

    @Test
    void aRequestThatWaitedLeavesGroqAloneAfterARefusalMeanwhile() {
        share.ask(page(), took(4_700));
        meanwhile = () -> assertThrows(AiProviderFailure.class, () -> share.ask(check(), fails(429)));
        AiProviderFailure failure = assertThrows(AiProviderFailure.class, () -> share.ask(page(), () -> {
            throw new AssertionError("sent while Groq is left alone");
        }));
        assertTrue(failure.isOperational());
        assertEquals(State.BUSY, share.state());
    }

    /** Two people can both be told there is room for one more. */
    @Test
    void theDayIsLookedAtAgainWhenARequestGoesOut() {
        share = share(13_500, 20);
        share.ask(page(), took(5_900));
        meanwhile = () -> share.ask(check(), took(2_000));
        assertEquals(null, share.refusal(page()));
        assertThrows(AiProviderFailure.class, () -> share.ask(page(), took(5_900)));
    }

    @Test
    void whenTheDaysTokensAreGoneTheShareIsUsedUpUntilTheyAreADayOld() {
        for (int page = 0; page < 9; page++) {
            assertEquals(State.READY, share.state(), "page " + page);
            share.ask(page(), took(6_000));
            clock.advance(Duration.ofMinutes(10));
        }
        assertEquals(State.USED_UP, share.state());
        assertEquals("share_used_up", share.refusal(prompt("x".repeat(18_000), 2_800)));
        clock.advance(Duration.ofHours(22)); // the first page was 23.5 hours ago
        assertEquals(State.USED_UP, share.state());
        clock.advance(Duration.ofMinutes(30));
        assertEquals(State.READY, share.state());
    }

    @Test
    void aPageNeedsRoomForItsCheckInTheDaysRequestsToo() {
        share = share(60_000, 3);
        share.ask(page(), took(1_000));
        assertEquals(State.READY, share.state());
        share.ask(prompt("check", 1_000), took(100));
        assertEquals(State.USED_UP, share.state());
        assertEquals(null, share.refusal(prompt("check", 1_000))); // the last one may still check a page
        share.ask(prompt("check", 1_000), took(100));
        assertEquals("share_used_up", share.refusal(prompt("check", 1_000)));
    }

    @Test
    void anAnswerThatDoesNotSayWhatItTookCostsWhatItAskedFor() {
        share = share(9_000, 20);
        share.ask(page(), took(0));
        assertEquals(State.USED_UP, share.state());
    }

    @Test
    void afterGroqSaysItIsBusyOrTurnsTheKeyDownPagesLeaveItAloneForAWhile() {
        share = share(9_000, 20); // room for one page, so a refusal that cost something would show
        for (int status : List.of(429, 401, 402, 403)) {
            assertEquals(State.READY, share.state());
            assertThrows(AiProviderFailure.class, () -> share.ask(page(), fails(status)));
            assertEquals(State.BUSY, share.state());
            assertEquals("resting", share.refusal(page()));
            clock.advance(GroqPageShare.REST);
        }
        assertEquals(State.READY, share.state());
    }

    @Test
    void anErrorFromGroqCostsNothingAndDoesNotStopTheNextPage() {
        for (int status : List.of(404, 413, 500, 502, 503)) {
            for (int press = 0; press < 5; press++) {
                assertThrows(AiProviderFailure.class, () -> share.ask(page(), fails(status)));
            }
        }
        assertEquals(State.READY, share.state());
        assertEquals(List.of(), waits);
    }

    /** No answer in time, or a 400 or 422 for broken JSON: it may have been written all the same, and then Groq counts it. */
    @Test
    void whatMayHaveBeenWrittenCostsWhatItAskedFor() {
        for (int status : List.of(0, 400, 422)) {
            share = share(9_000, 20);
            assertThrows(AiProviderFailure.class, () -> share.ask(page(), fails(status)));
            assertEquals(State.USED_UP, share.state(), "HTTP " + status);
        }
    }

    @Test
    void whatAMinuteCannotHoldIsNotSent() {
        assertEquals("too_long", share.refusal(prompt("x".repeat(19_000), 2_800)));
        assertEquals(null, share.refusal(prompt("x".repeat(18_000), 2_800)));
        // A letter outside ASCII is often a token by itself.
        assertEquals("too_long", share.refusal(prompt("水".repeat(6_000), 2_800)));
    }

    @Test
    void aPageCancelledWhileItWaitsItsTurnCostsNothing() {
        share = new GroqPageShare(true, 14_000, 20, clock, wait -> { throw new InterruptedException(); });
        share.ask(page(), took(5_900));
        AiProviderFailure stopped = assertThrows(AiProviderFailure.class, () -> share.ask(page(), took(5_900)));
        assertTrue(Thread.interrupted());
        assertFalse(stopped.isOperational());
        clock.advance(Duration.ofMinutes(2));
        assertEquals(State.READY, share.state());
    }

    @Test
    void itCanBeTurnedOff() {
        assertTrue(share.isOn());
        assertFalse(new GroqPageShare(false, 60_000, 20).isOn());
    }
}
