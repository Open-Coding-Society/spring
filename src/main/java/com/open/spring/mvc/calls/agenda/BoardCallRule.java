package com.open.spring.mvc.calls.agenda;

import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallDecision;
import com.open.spring.mvc.calls.CallDecision.Outcome;
import com.open.spring.mvc.calls.CallParticipant;
import com.open.spring.mvc.calls.CallPolicy;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallSupervisor;
import com.open.spring.mvc.calls.kit.CallJoinContext;
import com.open.spring.mvc.calls.kit.CallJoinRule;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.groups.CapstoneGroupMap;
import com.open.spring.mvc.groups.GroupsJpaRepository;

/**
 * Who goes into a board call (a mentor hour). It is a capstone team's own group room: any other room opened
 * as one refuses everybody with NOT_A_BOARD_CALL (the teams are the groups data/capstone_groups.json names).
 * And its mentor waits in the lobby until a teacher is connected, even before any student is: CallPolicy
 * lets a mentor alone in, but a board call is the team's, so the mentor never sits in it unsupervised and
 * every page can say so. Any other call is left to CallPolicy.
 */
@Component
public class BoardCallRule implements CallJoinRule {

    private final GroupsJpaRepository groups;
    private final CallPolicySettings policy;
    private final Supplier<CapstoneGroupMap> teams;
    private CapstoneGroupMap teamMap;

    /**
     * The app's map of teams when it has one; the calls beans can also start on their own (CallsBootTest), and
     * then the map is read from data/capstone_groups.json the first time a board call asks.
     */
    @Autowired
    public BoardCallRule(GroupsJpaRepository groups, CallPolicySettings policy, ObjectProvider<CapstoneGroupMap> teams) {
        this.groups = groups;
        this.policy = policy;
        this.teams = () -> teams.getIfAvailable(CapstoneGroupMap::new);
    }

    public BoardCallRule(GroupsJpaRepository groups, CallPolicySettings policy, CapstoneGroupMap teams) {
        this.groups = groups;
        this.policy = policy;
        this.teams = () -> teams;
    }

    @Override
    public Optional<CallDecision> check(CallJoinContext context) {
        CallRoomEntity room = context.room();
        if (!CallAgendaService.BOARD.equals(room.getPurpose())) {
            return Optional.empty();
        }
        if (!isTeamRoom(room)) {
            return Optional.of(CallDecision.refused(Outcome.DENY, CallAgendaService.NOT_A_BOARD_CALL));
        }
        if (isSupervised(context.joining()) && !CallPolicy.hasSupervisor(policy, context.present())) {
            return Optional.of(CallDecision.refused(Outcome.WAIT, CallSupervisor.WAITING_FOR_SUPERVISOR));
        }
        return Optional.empty();
    }

    // A capstone team's group, by the name the team's group has.
    private boolean isTeamRoom(CallRoomEntity room) {
        if (room.getContextType() != CallContextType.GROUP) {
            return false;
        }
        return groups.findById(Long.valueOf(room.getContextKey()))
                .map(group -> teamMap().all().containsValue(group.getName()))
                .orElse(false);
    }

    private synchronized CapstoneGroupMap teamMap() {
        if (teamMap == null) {
            teamMap = teams.get();
        }
        return teamMap;
    }

    // A mentor or a guest, as CallPolicy reads the roles: a teacher who also holds the mentor role is a teacher.
    private boolean isSupervised(CallParticipant participant) {
        if (CallPolicy.isSupervisor(policy, participant)) {
            return false;
        }
        return participant.roles().contains(CallRoles.GUEST)
                || policy.getSupervisedRoles().stream().anyMatch(participant.roles()::contains);
    }
}
