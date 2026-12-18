package com.open.spring.mvc.github.ship;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * A team's commits counted by week on the school's calendar: weeks start on Monday, and a commit belongs to
 * the day it was made in the school's time zone, so a week that crosses a clock change still holds its seven
 * days (dates are counted, never 168-hour blocks). At most MAX_WEEKS, the newest kept.
 */
final class GitHubTimelapseWeeks {

    /** One week: its Monday and how many commits it had. */
    record Week(LocalDate start, int commits) {}

    static final int MAX_WEEKS = 60;

    private GitHubTimelapseWeeks() {
    }

    static List<Week> count(LocalDate since, LocalDate today, Collection<Instant> commits, ZoneId zone) {
        LocalDate first = monday(since);
        LocalDate last = monday(today);
        if (last.isBefore(first)) {
            return List.of();
        }
        int[] counts = new int[(int) ChronoUnit.WEEKS.between(first, last) + 1];
        for (Instant at : commits) {
            if (at == null) {
                continue;
            }
            LocalDate day = LocalDate.ofInstant(at, zone);
            if (day.isBefore(since) || day.isAfter(today)) {
                continue;
            }
            counts[(int) ChronoUnit.WEEKS.between(first, monday(day))] += 1;
        }
        List<Week> weeks = new ArrayList<>();
        for (int i = Math.max(0, counts.length - MAX_WEEKS); i < counts.length; i++) {
            weeks.add(new Week(first.plusWeeks(i), counts[i]));
        }
        return weeks;
    }

    private static LocalDate monday(LocalDate day) {
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }
}
