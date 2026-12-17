package com.open.spring.mvc.calls.captions;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;

/**
 * calls.captions.*: live captions from a caption bot that joins a Galène call with a pass that may only
 * send captions. Off and test-only until a school has a caption service it has checked
 * (docs/calls-captions.md). Nothing in Spring keeps what was said.
 */
@Data
@Component
@ConfigurationProperties(prefix = "calls.captions")
public class CallCaptionsSettings {

    /** Whether moderators may turn captions on in a call. */
    private boolean enabled = false;

    /**
     * The caption bot's key (CALLS_CAPTIONS_BOT_KEY), sent in X-Caption-Bot-Key. Blank: no bot, and its
     * routes answer 404 CAPTIONS_OFF. Never logged.
     */
    private String botKey = "";

    /** The languages a moderator may pick, as the bot names them. */
    private List<String> languages = new ArrayList<>(List.of("en"));

    public boolean hasBot() {
        return enabled && botKey != null && !botKey.isBlank();
    }
}
