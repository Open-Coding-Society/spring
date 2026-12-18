package com.open.spring.mvc.calls.code;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Board in the room (calls.board.*). */
@Component
@ConfigurationProperties(prefix = "calls.board")
public class CallBoardSettings {

    /** Card titles a TV shows per column; the rest read "and N more". */
    private int tvCards = 6;

    public int getTvCards() {
        return tvCards;
    }

    public void setTvCards(int tvCards) {
        this.tvCards = tvCards;
    }
}
