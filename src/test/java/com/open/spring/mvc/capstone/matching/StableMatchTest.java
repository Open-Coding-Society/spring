package com.open.spring.mvc.capstone.matching;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** Teams propose down their rankings; each mentor keeps the teams they rank best, up to their capacity. */
class StableMatchTest {

    private static final List<String> TEAMS = List.of("/capstone/a/", "/capstone/b/", "/capstone/c/");
    private static final List<String> MENTORS = List.of("m1", "m2");

    private static List<String> pairs(List<StableMatch.Pair> pairs) {
        return pairs.stream().map(pair -> pair.team() + "=" + pair.mentor()).toList();
    }

    @Test
    void aMentorKeepsTheTeamsTheyRankBestUpToCapacity() {
        Map<String, List<String>> teams = Map.of("/capstone/a/", List.of("m1", "m2"), "/capstone/b/", List.of("m1", "m2"),
                "/capstone/c/", List.of("m1"));
        Map<String, List<String>> mentors = Map.of("m1", List.of("/capstone/c/", "/capstone/a/", "/capstone/b/"),
                "m2", List.of("/capstone/a/", "/capstone/b/"));

        assertEquals(List.of("/capstone/a/=m1", "/capstone/b/=m2", "/capstone/c/=m1"),
                pairs(StableMatch.propose(TEAMS, MENTORS, teams, mentors, 2)));
        assertEquals(List.of("/capstone/a/=m2", "/capstone/c/=m1"),
                pairs(StableMatch.propose(TEAMS, MENTORS, teams, mentors, 1)),
                "with one team each, b loses m1 to c and m2 to a");
    }

    @Test
    void onlyPairsBothSidesRankedMatchAndAMentorWithoutASheetTakesAnyTeam() {
        Map<String, List<String>> teams = Map.of("/capstone/a/", List.of("m1"), "/capstone/b/", List.of("m2"));
        Map<String, List<String>> mentors = Map.of("m1", List.of("/capstone/b/"));

        assertEquals(List.of("/capstone/b/=m2"), pairs(StableMatch.propose(TEAMS, MENTORS, teams, mentors, 2)),
                "m1 ranked only b, so a stays open; m2 sent no sheet and takes b");
    }

    @Test
    void aTeamWithoutASheetIsNeverPlaced() {
        assertEquals(List.of(), pairs(StableMatch.propose(TEAMS, MENTORS, Map.of(), Map.of("m1", TEAMS), 2)));
    }
}
