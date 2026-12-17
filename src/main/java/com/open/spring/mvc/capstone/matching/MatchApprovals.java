package com.open.spring.mvc.capstone.matching;

/** How a confirmed match night pair is approved: through the existing Capstone mentor approval (CapstoneMatchApprovals). */
public interface MatchApprovals {

    /** What one approval did: approved, already (was approved before) or refused; the team's group; a warning for staff. */
    record Approval(String status, String group, String warning) {}

    Approval approve(String mentorUid, String project, String staffUid);
}
