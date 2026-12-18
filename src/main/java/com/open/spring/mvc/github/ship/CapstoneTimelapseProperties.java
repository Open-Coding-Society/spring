package com.open.spring.mvc.github.ship;

import java.time.LocalDate;
import java.time.Month;
import java.time.format.DateTimeParseException;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;

/** capstone.timelapse.* : where the built-in-public timelapse starts counting. */
@Component
@ConfigurationProperties(prefix = "capstone.timelapse")
@Data
public class CapstoneTimelapseProperties {

    /** The first day counted, as 2026-09-02. Blank (or not a date) counts from August 1 of the school year. */
    private String since = "";

    /** The first day counted, for a school whose today is this date. */
    public LocalDate start(LocalDate today) {
        if (since != null && !since.isBlank()) {
            try {
                LocalDate set = LocalDate.parse(since.trim());
                if (!set.isAfter(today)) {
                    return set;
                }
            } catch (DateTimeParseException ignored) {
                // Not a date: the school year's start, as when it is blank.
            }
        }
        LocalDate august = LocalDate.of(today.getYear(), Month.AUGUST, 1);
        return today.isBefore(august) ? august.minusYears(1) : august;
    }
}
