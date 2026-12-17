package com.open.spring.mvc.capstone.matching;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deferred acceptance with teams proposing: each team asks the mentors it ranked, best first; a mentor holds the
 * teams they rank best, up to their capacity, and lets the rest go to ask their next mentor. A pair forms only
 * when the team ranked the mentor and the mentor ranked the team, except that a mentor who sent no sheet takes
 * any team (in the order teams are listed). A team that sent no sheet is never placed. The result is stable:
 * no team and mentor would both rather have each other than what they got.
 */
public final class StableMatch {

    /** One proposed pair. */
    public record Pair(String team, String mentor) {}

    private StableMatch() {
    }

    public static List<Pair> propose(List<String> teams, List<String> mentors, Map<String, List<String>> teamRanks,
            Map<String, List<String>> mentorRanks, int capacity) {
        Map<String, Integer> asked = new HashMap<>();
        Map<String, List<String>> held = new LinkedHashMap<>();
        mentors.forEach(mentor -> held.put(mentor, new ArrayList<>()));
        Deque<String> free = new ArrayDeque<>(teams.stream().filter(teamRanks::containsKey).toList());
        while (!free.isEmpty()) {
            String team = free.pollFirst();
            List<String> wants = teamRanks.get(team);
            int next = asked.getOrDefault(team, 0);
            if (next >= wants.size()) {
                continue;
            }
            asked.put(team, next + 1);
            String mentor = wants.get(next);
            if (!held.containsKey(mentor) || !acceptable(mentorRanks.get(mentor), team)) {
                free.addFirst(team);
                continue;
            }
            List<String> keeps = held.get(mentor);
            keeps.add(team);
            keeps.sort(Comparator.comparingInt(kept -> rank(mentorRanks.get(mentor), teams, kept)));
            if (keeps.size() > capacity) {
                free.addFirst(keeps.remove(keeps.size() - 1));
            }
        }
        List<Pair> pairs = new ArrayList<>();
        held.forEach((mentor, kept) -> kept.forEach(team -> pairs.add(new Pair(team, mentor))));
        pairs.sort(Comparator.comparingInt((Pair pair) -> teams.indexOf(pair.team())).thenComparing(Pair::mentor));
        return pairs;
    }

    private static boolean acceptable(List<String> mentorsRanking, String team) {
        return mentorsRanking == null || mentorsRanking.contains(team);
    }

    // A mentor without a sheet keeps teams in the order they are listed.
    private static int rank(List<String> mentorsRanking, List<String> teams, String team) {
        return mentorsRanking == null ? teams.indexOf(team) : mentorsRanking.indexOf(team);
    }
}
