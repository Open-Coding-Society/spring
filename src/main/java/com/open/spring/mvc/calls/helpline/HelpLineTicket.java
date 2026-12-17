package com.open.spring.mvc.calls.helpline;

import java.time.Instant;

/**
 * One row of help_request_teams: a Help Desk request put on a capstone team's help line. Its id is the
 * ticket number the queue and the TV show; the visit columns are set once a mentor answers it.
 */
public record HelpLineTicket(long ticket, String requestId, long groupId, String team, String course,
        String linkedByUid, Instant linkedAt, String visitByUid, String visitByName, Instant visitAt) {

    public boolean visited() {
        return visitByUid != null;
    }
}
