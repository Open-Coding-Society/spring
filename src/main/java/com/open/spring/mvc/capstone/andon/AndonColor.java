package com.open.spring.mvc.capstone.andon;

import java.util.Locale;

import org.springframework.http.HttpStatus;

import com.open.spring.mvc.calls.CallException;

/** A team's light: on track, stuck but it can wait, or blocked. No light set today is no row at all. */
public enum AndonColor {
    GREEN, YELLOW, RED;

    /** The colour a request names, in any case; 400 INVALID_COLOR for anything else. */
    public static AndonColor parse(String value) {
        if (value != null) {
            String name = value.trim().toUpperCase(Locale.ROOT);
            for (AndonColor color : values()) {
                if (color.name().equals(name)) {
                    return color;
                }
            }
        }
        throw new CallException(HttpStatus.BAD_REQUEST, "INVALID_COLOR");
    }
}
