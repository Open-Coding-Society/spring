package com.open.spring.mvc.calls.wall;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;

/** calls.wall.*: the supervision wall (/calls/wall/), where a teacher watches several live calls at once. */
@Data
@Component
@ConfigurationProperties(prefix = "calls.wall")
public class CallWallSettings {

    /** The most calls one wall shows at once. */
    private int maxRooms = 6;

    /**
     * Whether a teacher watching from the wall counts as a supervisor in the calls it shows (so a mentor
     * may join). Off: only a teacher in the call itself supervises it.
     */
    private boolean countsAsSupervision = false;
}
