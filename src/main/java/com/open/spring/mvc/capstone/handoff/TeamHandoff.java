package com.open.spring.mvc.capstone.handoff;

import java.time.Instant;
import java.util.List;

/**
 * One row of capstone_handoff: a team's notes for whoever takes the project on next (what works, what's next, the
 * gotchas and links), who saved them last, and the team a teacher linked them to.
 */
public record TeamHandoff(long groupId, String works, String next, String gotchas, List<String> links,
        String updatedByUid, String updatedByName, Instant updatedAt, Long inheritedByGroupId, String linkedByUid,
        Instant linkedAt) {
}
