package com.open.spring.mvc.capstone.andon;

import java.time.Instant;

/** One row of capstone_andon: a team's light as someone set it, and the teacher's "On my way" once given. */
public record AndonLight(long id, long groupId, AndonColor color, String reason, String setByUid, String setByName,
        Instant setAt, String acknowledgedByUid, String acknowledgedByName, Instant acknowledgedAt) {

    public boolean acknowledged() {
        return acknowledgedAt != null;
    }
}
